(ns athens.utils.in-flight-test
  (:require
    [athens.utils.in-flight :as in-flight]
    [clojure.test           :as t]))


(t/deftest reserve!-succeeds-once-per-id-test
  (let [id (str (random-uuid))]
    (t/is (true? (in-flight/reserve! id))
          "first reservation for a fresh id succeeds")
    (t/is (false? (in-flight/reserve! id))
          "a second reservation for the same id fails - this is the whole
          point: it's what closes the window a plain @db/dsdb read can't
          see (queued-but-not-yet-applied work), confirmed live corrupting
          real task data before this existed")))


(t/deftest reserve!-is-independent-per-id-test
  (let [id-a (str (random-uuid))
        id-b (str (random-uuid))]
    (t/is (true? (in-flight/reserve! id-a)))
    (t/is (true? (in-flight/reserve! id-b))
          "a different id is never blocked by an unrelated one's reservation")))


(t/deftest release!-allows-a-fresh-reservation-test
  (let [id (str (random-uuid))]
    (t/is (true? (in-flight/reserve! id)))
    (t/is (false? (in-flight/reserve! id))
          "reserved, so a concurrent second call is still blocked")
    (in-flight/release! id)
    (t/is (true? (in-flight/reserve! id))
          "once released, a later, non-concurrent call is free to proceed -
          this is the basic ownership primitive used by one-time transitions;
          repeatable latest-wins actions use run-or-queue-latest! below")))


(t/deftest run-or-queue-latest!-serializes-and-coalesces-test
  (let [id    [:latest (str (random-uuid))]
        calls (atom [])
        work  (fn [value] #(swap! calls conj value))]
    (t/is (true? (in-flight/run-or-queue-latest! id (work :first))))
    (t/is (= [:first] @calls))
    (t/is (false? (in-flight/run-or-queue-latest! id (work :obsolete))))
    (t/is (false? (in-flight/run-or-queue-latest! id (work :latest))))
    (t/is (= [:first] @calls) "pending work cannot interleave")
    (in-flight/complete! id)
    (t/is (= [:first :latest] @calls) "only the newest pending intent runs")
    (t/is (false? (in-flight/run-or-queue-latest! id (work :after-latest)))
          "the reservation remains held while the successor runs")
    (in-flight/complete! id)
    (t/is (= [:first :latest :after-latest] @calls))
    (in-flight/complete! id)
    (t/is (true? (in-flight/run-or-queue-latest! id (work :fresh)))
          "completion with no successor releases the operation")))
