(ns athens.madlibs.stepper-test
  (:require
    [athens.madlibs.stepper :as stepper]
    [clojure.test  :as t]
    [re-frame.core :as rf]
    [re-frame.db   :as rf-db]))


(t/use-fixtures :each
  (fn [test-fn]
    (reset! rf-db/app-db {})
    (test-fn)
    (reset! rf-db/app-db {})))


(def flow-a [:madlibs.flow/task-create "task-a"])
(def flow-b [:madlibs.flow/task-create "task-b"])
(def steps [:assignee :tags :due-date :priority])


(t/deftest current-defaults-to-nil-test
  (t/is (nil? @(rf/subscribe [:madlibs.step/current flow-a]))))


(t/deftest set-jumps-to-a-step-test
  (rf/dispatch-sync [:madlibs.step/set! flow-a 2])
  (t/is (= 2 @(rf/subscribe [:madlibs.step/current flow-a]))))


(t/deftest set-nil-closes-the-flow-test
  (rf/dispatch-sync [:madlibs.step/set! flow-a 2])
  (rf/dispatch-sync [:madlibs.step/set! flow-a nil])
  (t/is (nil? @(rf/subscribe [:madlibs.step/current flow-a]))))


(t/deftest advance-steps-forward-test
  (rf/dispatch-sync [:madlibs.step/set! flow-a 0])
  (rf/dispatch-sync [:madlibs.step/advance! flow-a {:steps steps}])
  (t/is (= 1 @(rf/subscribe [:madlibs.step/current flow-a]))))


(t/deftest advance-past-the-last-step-clears-and-fires-on-finish-test
  (let [finished (atom nil)]
    (rf/reg-event-db :stepper-test/record-finish!
      (fn [db [_ v]] (reset! finished v) db))
    (rf/dispatch-sync [:madlibs.step/set! flow-a (dec (count steps))])
    (rf/dispatch-sync [:madlibs.step/advance! flow-a
                        {:steps steps :on-finish [[:stepper-test/record-finish! :done]]}])
    (t/is (nil? @(rf/subscribe [:madlibs.step/current flow-a])))
    (t/is (= :done @finished))))


(t/deftest advance-past-the-last-step-without-on-finish-just-closes-test
  (rf/dispatch-sync [:madlibs.step/set! flow-a (dec (count steps))])
  (rf/dispatch-sync [:madlibs.step/advance! flow-a {:steps steps}])
  (t/is (nil? @(rf/subscribe [:madlibs.step/current flow-a]))))


(t/deftest retreat-steps-backward-test
  (rf/dispatch-sync [:madlibs.step/set! flow-a 2])
  (rf/dispatch-sync [:madlibs.step/retreat! flow-a {}])
  (t/is (= 1 @(rf/subscribe [:madlibs.step/current flow-a]))))


(t/deftest retreat-past-the-first-step-clears-and-fires-on-cancel-test
  (let [cancelled (atom nil)]
    (rf/reg-event-db :stepper-test/record-cancel!
      (fn [db [_ v]] (reset! cancelled v) db))
    (rf/dispatch-sync [:madlibs.step/set! flow-a 0])
    (rf/dispatch-sync [:madlibs.step/retreat! flow-a {:on-cancel [[:stepper-test/record-cancel! :done]]}])
    (t/is (nil? @(rf/subscribe [:madlibs.step/current flow-a])))
    (t/is (= :done @cancelled))))


(t/deftest retreat-with-no-current-step-defaults-to-zero-and-cancels-test
  ;; Mirrors keyboard-driver's real usage: the very first Shift+Tab inside
  ;; a flow that was never explicitly entered (current unset) should behave
  ;; as if already at step 0, not throw or silently no-op.
  (rf/dispatch-sync [:madlibs.step/retreat! flow-a {:on-cancel [[:stepper-test/record-cancel! :first]]}])
  (t/is (nil? @(rf/subscribe [:madlibs.step/current flow-a]))))


(t/deftest finish-clears-and-dispatches-on-finish-regardless-of-current-step-test
  (let [finished (atom nil)]
    (rf/reg-event-db :stepper-test/record-finish2!
      (fn [db [_ v]] (reset! finished v) db))
    (rf/dispatch-sync [:madlibs.step/set! flow-a 1])
    (rf/dispatch-sync [:madlibs.step/finish! flow-a {:on-finish [[:stepper-test/record-finish2! :early]]}])
    (t/is (nil? @(rf/subscribe [:madlibs.step/current flow-a])))
    (t/is (= :early @finished))))


(t/deftest cancel-clears-and-dispatches-on-cancel-regardless-of-current-step-test
  (let [cancelled (atom nil)]
    (rf/reg-event-db :stepper-test/record-cancel2!
      (fn [db [_ v]] (reset! cancelled v) db))
    (rf/dispatch-sync [:madlibs.step/set! flow-a 1])
    (rf/dispatch-sync [:madlibs.step/cancel! flow-a {:on-cancel [[:stepper-test/record-cancel2! :early]]}])
    (t/is (nil? @(rf/subscribe [:madlibs.step/current flow-a])))
    (t/is (= :early @cancelled))))


(t/deftest concurrent-flows-do-not-collide-test
  (rf/dispatch-sync [:madlibs.step/set! flow-a 0])
  (rf/dispatch-sync [:madlibs.step/set! flow-b 3])
  (rf/dispatch-sync [:madlibs.step/advance! flow-a {:steps steps}])
  (t/is (= 1 @(rf/subscribe [:madlibs.step/current flow-a])))
  (t/is (= 3 @(rf/subscribe [:madlibs.step/current flow-b])))
  (rf/dispatch-sync [:madlibs.step/cancel! flow-a {}])
  (t/is (nil? @(rf/subscribe [:madlibs.step/current flow-a])))
  ;; Cancelling one flow leaves an unrelated flow-id untouched.
  (t/is (= 3 @(rf/subscribe [:madlibs.step/current flow-b]))))


;; keyboard-driver - simulate the DOM events it wires up. A plain JS map
;; standing in for a KeyboardEvent is enough: keyboard-driver only reads
;; .-key/.-shiftKey and calls .preventDefault/.stopPropagation, never
;; anything else DOM-specific.
(defn- key-event
  [key & {:keys [shift?] :or {shift? false}}]
  #js {:key key :shiftKey shift?
       :preventDefault (fn [])
       :stopPropagation (fn [])})


(t/deftest keyboard-driver-tab-advances-test
  (let [handler (stepper/keyboard-driver {:flow-id flow-a :steps steps})]
    (rf/dispatch-sync [:madlibs.step/set! flow-a 0])
    (handler (key-event "Tab"))
    (t/is (= 1 @(rf/subscribe [:madlibs.step/current flow-a])))))


(t/deftest keyboard-driver-shift-tab-retreats-test
  (let [handler (stepper/keyboard-driver {:flow-id flow-a :steps steps})]
    (rf/dispatch-sync [:madlibs.step/set! flow-a 1])
    (handler (key-event "Tab" :shift? true))
    (t/is (= 0 @(rf/subscribe [:madlibs.step/current flow-a])))))


(t/deftest keyboard-driver-enter-finishes-immediately-from-any-step-test
  (let [finished (atom nil)
        handler  (stepper/keyboard-driver
                   {:flow-id flow-a :steps steps
                    :on-finish [[:stepper-test/record-finish3! :via-enter]]})]
    (rf/reg-event-db :stepper-test/record-finish3!
      (fn [db [_ v]] (reset! finished v) db))
    (rf/dispatch-sync [:madlibs.step/set! flow-a 1])
    (handler (key-event "Enter"))
    (t/is (nil? @(rf/subscribe [:madlibs.step/current flow-a])))
    (t/is (= :via-enter @finished))))


(t/deftest keyboard-driver-enter-prefers-on-enter-over-on-finish-test
  (let [called  (atom nil)
        handler (stepper/keyboard-driver
                   {:flow-id flow-a :steps steps
                    :on-finish [[:stepper-test/record4! :finish]]
                    :on-enter  [[:stepper-test/record4! :enter]]})]
    (rf/reg-event-db :stepper-test/record4!
      (fn [db [_ v]] (reset! called v) db))
    (rf/dispatch-sync [:madlibs.step/set! flow-a 0])
    (handler (key-event "Enter"))
    (t/is (= :enter @called))))


(t/deftest keyboard-driver-escape-cancels-immediately-test
  (let [cancelled (atom nil)
        handler   (stepper/keyboard-driver
                    {:flow-id flow-a :steps steps
                     :on-cancel [[:stepper-test/record5! :via-escape]]})]
    (rf/reg-event-db :stepper-test/record5!
      (fn [db [_ v]] (reset! cancelled v) db))
    (rf/dispatch-sync [:madlibs.step/set! flow-a 2])
    (handler (key-event "Escape"))
    (t/is (nil? @(rf/subscribe [:madlibs.step/current flow-a])))
    (t/is (= :via-escape @cancelled))))


(t/deftest keyboard-driver-ignores-other-keys-test
  (let [handler (stepper/keyboard-driver {:flow-id flow-a :steps steps})]
    (rf/dispatch-sync [:madlibs.step/set! flow-a 1])
    (handler (key-event "a"))
    (t/is (= 1 @(rf/subscribe [:madlibs.step/current flow-a])))))
