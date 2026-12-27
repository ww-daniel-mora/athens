(ns athens.lib.in-flight.core-test
  "What running the newest work promises. Uses only its public functions."
  (:require
    [athens.lib.in-flight.core :as in-flight]
    [cljs.test                 :refer-macros [deftest is testing]]
    [re-frame.core             :as rf]
    [re-frame.db               :as rf-db]))


(defn- done!
  [id]
  (rf/dispatch-sync (in-flight/done id)))


(defn- an-id
  "An id like the app's own, new for each call."
  []
  [:query-move (str (random-uuid))])


(defn- recorder
  "Returns the list of what ran, and a maker of work that adds `value` to it."
  []
  (let [ran (atom [])]
    [ran (fn [value] #(swap! ran conj value))]))


(deftest running-work
  (let [id         (an-id)
        [ran work] (recorder)]
    (testing "does it at once and says so"
      (is (true? (in-flight/run-latest! id (work :first))))
      (is (= [:first] @ran)))
    (testing "waits while work with the same id goes on, and says so"
      (is (false? (in-flight/run-latest! (vec (seq id)) (work :older))))
      (is (false? (in-flight/run-latest! id (work :old))))
      (is (false? (in-flight/run-latest! id (work :newest))))
      (is (= [:first] @ran)))
    (testing "keeps only the newest of what waits"
      (done! id)
      (is (= [:first :newest] @ran))
      (done! id)
      (is (= [:first :newest] @ran)))))


(deftest work-with-another-id
  (let [id         (an-id)
        other      (an-id)
        [ran work] (recorder)]
    (in-flight/run-latest! id (work :first))
    (testing "does not wait"
      (is (true? (in-flight/run-latest! other (work :other))))
      (is (= [:first :other] @ran)))
    (testing "ends on its own"
      (in-flight/run-latest! id (work :second))
      (done! other)
      (is (= [:first :other] @ran))
      (is (false? (in-flight/run-latest! id (work :third)))))))


(deftest ending-work
  (let [id         (an-id)
        [ran work] (recorder)]
    (in-flight/run-latest! id (work :first))
    (in-flight/run-latest! id (work :second))
    (testing "starts the work that waits, which then goes on"
      (done! id)
      (is (= [:first :second] @ran))
      (is (false? (in-flight/run-latest! id (work :third))))
      (is (= [:first :second] @ran))
      (done! id)
      (is (= [:first :second :third] @ran)))
    (testing "leaves the id free when nothing waits"
      (done! id)
      (is (true? (in-flight/run-latest! id (work :fourth))))
      (is (= [:first :second :third :fourth] @ran)))))


(deftest ids-that-wait-together
  (let [id         (an-id)
        other      (an-id)
        [ran work] (recorder)]
    (in-flight/run-latest! id (work :first))
    (in-flight/run-latest! other (work :other))
    (testing "each keep their own newest work"
      (in-flight/run-latest! id (work :second))
      (in-flight/run-latest! other (work :other-second))
      (done! id)
      (is (= [:first :other :second] @ran))
      (done! other)
      (is (= [:first :other :second :other-second] @ran)))))


(deftest ending-what-has-no-work
  (let [never      (an-id)
        ended      (an-id)
        waited     (an-id)
        other      (an-id)
        [ran work] (recorder)]
    (in-flight/run-latest! ended (work :ended))
    (done! ended)
    (in-flight/run-latest! waited (work :old))
    (in-flight/run-latest! waited (work :waited))
    (done! waited)
    (done! waited)
    (in-flight/run-latest! other (work :other))
    (in-flight/run-latest! other (work :other-second))
    (let [before @ran]
      (doseq [[what id] {"never used"                  never
                         "whose work ended"            ended
                         "whose work ended after a wait" waited}]
        (testing (str "does nothing for an id " what)
          (done! id)
          (is (= before @ran))
          (is (true? (in-flight/run-latest! id (constantly nil))))
          (is (false? (in-flight/run-latest! id (constantly nil))))))
      (testing "leaves the work of another id going on, and what waits for it"
        (is (false? (in-flight/run-latest! other (work :other-newest))))
        (done! other)
        (is (= (conj before :other-newest) @ran))))))


(deftest work-that-throws
  (let [id         (an-id)
        [ran work] (recorder)]
    (testing "gives the exception to the caller"
      (is (thrown-with-msg? js/Error #"broken"
            (in-flight/run-latest! id #(throw (js/Error. "broken"))))))
    (testing "keeps the id busy until the work is said to have ended"
      (is (false? (in-flight/run-latest! id (work :later))))
      (is (= [] @ran))
      (done! id)
      (is (= [:later] @ran))
      (done! id)
      (is (true? (in-flight/run-latest! id (work :last)))))))


(deftest the-app-state
  (let [id     (an-id)
        before {:athena/open true, :editing/uid "9a3c"}
        saved  @rf-db/app-db]
    (reset! rf-db/app-db before)
    (testing "stays as it is, with work that waits and without"
      (in-flight/run-latest! id (constantly nil))
      (in-flight/run-latest! id (constantly nil))
      (dotimes [_ 3]
        (done! id)
        (is (= before @rf-db/app-db))))
    (reset! rf-db/app-db saved)))
