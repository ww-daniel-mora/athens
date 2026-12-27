(ns athens.lib.stepper.core-test
  "What the stepper promises. Uses only its public functions."
  (:require
    [athens.lib.stepper.core :as stepper]
    [clojure.test            :refer [async deftest is testing use-fixtures]]
    [re-frame.core           :as rf]
    [re-frame.db             :as rf-db]
    [reagent.core            :as r]))


;; Map form: cljs.test only waits for an async test with a map fixture.
(use-fixtures :each
  {:before (fn [] (reset! rf-db/app-db {}))
   :after  (fn [] (reset! rf-db/app-db {}))})


(def ^:private sentence [:madlibs.flow/typed-create "5b0e2a91c"])
(def ^:private other [:madlibs.flow/typed-create "d41f7c6a0"])
(def ^:private steps [:assignee :tags :due-date :priority])

(def ^:private heard (atom []))


(rf/reg-event-db
  ::heard
  (fn [db [_ what]]
    (swap! heard conj what)
    db))


(def ^:private events
  {:on-finish [[::heard :finished] [::heard :finished-too]]
   :on-cancel [[::heard :cancelled] [::heard :cancelled-too]]})


(def ^:private finished [:finished :finished-too])
(def ^:private cancelled [:cancelled :cancelled-too])


(defn- after-events
  "Runs `check` after the events that were dispatched have run. `:dispatch-n`
  goes through the queue of re-frame."
  [check]
  (js/setTimeout check 30))


(defn- rest-of-app-state
  "Everything but the current field of `sentence`: `other` is open too."
  []
  [(stepper/current other) (:editing/uid @rf-db/app-db)])


(def ^:private untouched [3 "9a3c"])


(defn- reset-all!
  "Starts with something else in the app state, and with `other` on field 3."
  []
  (reset! rf-db/app-db {:editing/uid "9a3c"})
  (stepper/go-to! other 3)
  (reset! heard []))


(defn- key-event
  "A stand-in for a keyboard event. `calls` records what the handler does to it."
  [calls key & {:keys [shift? value]}]
  #js {:key             key
       :shiftKey        (boolean shift?)
       :target          #js {:value value}
       :preventDefault  #(swap! calls conj :prevented)
       :stopPropagation #(swap! calls conj :stopped)})


(defn- press!
  "Sends a key to a handler for `sentence`, made with `options`."
  [options key & more]
  ((stepper/on-key (merge {:flow-id sentence :steps steps} events options))
   (apply key-event (atom []) key more)))


(deftest the-current-field
  (reset-all!)
  (testing "is nil when nobody is filling the sentence in"
    (is (nil? (stepper/current sentence))))
  (testing "is the field that was made current, at once"
    (stepper/go-to! sentence 2)
    (is (= 2 (stepper/current sentence)))
    (stepper/go-to! sentence 0)
    (is (= 0 (stepper/current sentence))))
  (testing "is separate for each sentence"
    (stepper/go-to! sentence 1)
    (stepper/go-to! other 3)
    (stepper/next! sentence {:steps steps})
    (is (= [2 3] [(stepper/current sentence) (stepper/current other)]))
    (stepper/close! sentence)
    (is (= [nil 3] [(stepper/current sentence) (stepper/current other)]))))


(deftest a-view-of-the-current-field
  (reset-all!)
  (testing "follows the answer, and stays still for anything else"
    (let [answers (atom [])
          view    (r/track! #(swap! answers conj (stepper/current sentence)))
          step!   (fn [change!] (change!) (r/flush))]
      (step! #(stepper/go-to! sentence 1))
      (step! #(stepper/next! sentence {:steps steps}))
      (step! #(stepper/go-to! other 3))
      (step! #(swap! rf-db/app-db assoc :editing/uid "9a3c"))
      (step! #(stepper/close! sentence))
      (step! #(stepper/go-to! sentence 1))
      (r/dispose! view)
      (is (= [nil 1 2 nil 1] @answers)))))


(deftest going-one-field-on
  (async done
         (reset-all!)
         (testing "goes to the next field, at once"
           (stepper/go-to! sentence 1)
           (stepper/next! sentence (assoc events :steps steps))
           (is (= 2 (stepper/current sentence))))
         (testing "counts a sentence that nobody fills in as at field 0"
           (stepper/close! sentence)
           (stepper/next! sentence {:steps steps})
           (is (= 1 (stepper/current sentence))))
         (testing "closes the sentence after the last field"
           (stepper/go-to! sentence 3)
           (stepper/next! sentence (assoc events :steps steps))
           (is (nil? (stepper/current sentence))))
         (after-events
           (fn []
             (testing "dispatches :on-finish after the last field, and only then"
               (is (= finished @heard)))
             (testing "finishes without :on-finish"
               (stepper/go-to! sentence 3)
               (stepper/next! sentence {:steps steps})
               (is (nil? (stepper/current sentence))))
             (testing "leaves everything else alone"
               (is (= untouched (rest-of-app-state))))
             (done)))))


(deftest closing
  (async done
         (reset-all!)
         (swap! rf-db/app-db assoc :editing/uid "9a3c")
         (let [before @rf-db/app-db]
           (stepper/go-to! sentence 2)
           (testing "leaves the sentence at once"
             (stepper/close! sentence)
             (is (nil? (stepper/current sentence))))
           (testing "keeps the rest of the app state"
             (is (= before (select-keys @rf-db/app-db (keys before))))))
         (after-events
           (fn []
             (testing "dispatches nothing"
               (is (= [] @heard)))
             (done)))))


(deftest the-closed-app-state
  (reset-all!)
  (swap! rf-db/app-db assoc :editing/uid "9a3c" :typed/open #{"5b0e2a91c"})
  (stepper/go-to! sentence 2)
  (stepper/go-to! other 3)
  (let [before @rf-db/app-db
        after  (stepper/closed before sentence)]
    (testing "leaves the given app state as the current one"
      (is (= 2 (stepper/current sentence))))
    (testing "keeps everything else"
      (is (= {:editing/uid "9a3c" :typed/open #{"5b0e2a91c"}}
             (select-keys after [:editing/uid :typed/open]))))
    (testing "has the sentence closed and the others open"
      (reset! rf-db/app-db after)
      (is (= [nil 3] [(stepper/current sentence) (stepper/current other)])))))


(deftest tab
  (async done
         (reset-all!)
         (testing "goes one field on"
           (stepper/go-to! sentence 1)
           (press! {} "Tab")
           (is (= 2 (stepper/current sentence))))
         (testing "closes the sentence after the last field"
           (stepper/go-to! sentence 3)
           (press! {} "Tab")
           (is (nil? (stepper/current sentence))))
         (after-events
           (fn []
             (testing "finishes the sentence after the last field"
               (is (= finished @heard)))
             (done)))))


(deftest shift-tab
  (async done
         (reset-all!)
         (testing "goes one field back"
           (stepper/go-to! sentence 2)
           (press! {} "Tab" :shift? true)
           (is (= 1 (stepper/current sentence))))
         (testing "closes the sentence on field 0"
           (stepper/go-to! sentence 0)
           (press! {} "Tab" :shift? true)
           (is (nil? (stepper/current sentence))))
         (after-events
           (fn []
             (testing "cancels the sentence on field 0"
               (is (= cancelled @heard)))
             (reset! heard [])
             (press! {} "Tab" :shift? true)
             (after-events
               (fn []
                 (testing "counts a sentence that nobody fills in as at field 0"
                   (is (= cancelled @heard))
                   (is (nil? (stepper/current sentence))))
                 (done)))))))


(deftest enter
  (async done
         (reset-all!)
         (testing "closes the sentence from any field"
           (stepper/go-to! sentence 1)
           (press! {} "Enter")
           (is (nil? (stepper/current sentence))))
         (after-events
           (fn []
             (testing "finishes the sentence"
               (is (= finished @heard)))
             (done)))))


(deftest escape
  (async done
         (reset-all!)
         (testing "closes the sentence from any field"
           (stepper/go-to! sentence 2)
           (press! {} "Escape")
           (is (nil? (stepper/current sentence))))
         (after-events
           (fn []
             (testing "cancels the sentence"
               (is (= cancelled @heard)))
             (done)))))


(deftest a-key-and-everything-else
  (testing "every key that is acted on leaves the other sentences and the app state alone"
    (doseq [[key shift?] [["Tab" false] ["Tab" true] ["Enter" false] ["Escape" false] ["Backspace" false]]
            field        [nil 0 1 3]]
      (reset-all!)
      (when field
        (stepper/go-to! sentence field))
      ;; No events: they would run during the next test.
      (press! {:fields {} :on-backspace-exhausted (constantly nil) :on-finish nil :on-cancel nil}
              key :shift? shift? :value "")
      (is (= untouched (rest-of-app-state)) (str key " " shift? " from field " (pr-str field))))))


(deftest enter-and-escape-from-every-field
  (async done
         (reset-all!)
         (doseq [field [nil 0 1 3]]
           (when field
             (stepper/go-to! sentence field))
           (press! {} "Enter")
           (press! {} "Escape"))
         (after-events
           (fn []
             (testing "finish and cancel, also when nobody is filling the sentence in"
               (is (= (apply concat (repeat 4 (concat finished cancelled))) @heard))
               (is (nil? (stepper/current sentence))))
             (done)))))


(defn- fields
  "Every field has a value but `:tags`. `cleared` records what is cleared."
  [cleared]
  (into {}
        (map (fn [[step value]]
               [step {:value value :clear! #(swap! cleared conj step)}]))
        {:assignee "Ada" :tags nil :due-date false :priority "high"}))


(deftest backspace-in-an-empty-field
  (async done
         (reset-all!)
         (let [cleared   (atom [])
               exhausted (atom [])
               options   {:fields                 (fields cleared)
                          :on-backspace-exhausted #(swap! exhausted conj @cleared)}
               backspace #(press! options "Backspace" :value %)]
           (testing "clears the value of that field and goes one field back"
             (stepper/go-to! sentence 3)
             (backspace "")
             (is (= [:priority] @cleared))
             (is (= 2 (stepper/current sentence))))
           (testing "clears a value that is false"
             (backspace "")
             (is (= [:priority :due-date] @cleared)))
           (testing "does not clear a value that is nil, and goes back"
             (backspace "")
             (is (= [:priority :due-date] @cleared))
             (is (= 0 (stepper/current sentence))))
           (testing "calls :on-backspace-exhausted on field 0 only, after the clearing"
             (is (= [] @exhausted))
             (backspace "")
             (is (= [[:priority :due-date :assignee]] @exhausted)))
           (testing "keeps the sentence open on field 0"
             (is (= 0 (stepper/current sentence))))
           (testing "takes a field with only spaces as empty"
             (stepper/go-to! sentence 3)
             (backspace "  ")
             (is (= 2 (stepper/current sentence))))
           (testing "counts a sentence that nobody fills in as at field 0"
             (stepper/close! sentence)
             (reset! cleared [])
             (reset! exhausted [])
             (backspace "")
             (is (= [:assignee] @cleared))
             (is (= [[:assignee]] @exhausted))))
         (after-events
           (fn []
             (testing "neither finishes nor cancels"
               (is (= [] @heard)))
             (done)))))


(deftest a-key-that-is-not-acted-on
  (reset-all!)
  (let [cleared (atom [])
        full    {:fields (fields cleared) :on-backspace-exhausted #(swap! cleared conj :exhausted)}]
    (doseq [field [nil 0 1 3]
            [what options key value]
            [["a letter" full "a" ""]
             ["Backspace in a field with text" full "Backspace" "med"]
             ["Backspace without :fields" (dissoc full :fields) "Backspace" ""]
             ["Backspace without :on-backspace-exhausted" (dissoc full :on-backspace-exhausted) "Backspace" ""]]]
      (testing (str "stays with the browser: " what ", on field " (pr-str field))
        (if field
          (stepper/go-to! sentence field)
          (stepper/close! sentence))
        (let [calls (atom [])]
          ((stepper/on-key (merge {:flow-id sentence :steps steps} options))
           (key-event calls key :value value))
          (is (= [] @calls))
          (is (= [] @cleared))
          (is (= field (stepper/current sentence))))))))


(deftest a-key-that-is-acted-on
  (reset-all!)
  (testing "is kept from the browser and from the elements around"
    (doseq [[key shift?] [["Tab" false] ["Tab" true] ["Enter" false] ["Escape" false] ["Backspace" false]]]
      (stepper/go-to! sentence 2)
      (let [calls (atom [])]
        ((stepper/on-key {:flow-id sentence :steps steps :fields {} :on-backspace-exhausted identity})
         (key-event calls key :shift? shift? :value ""))
        (is (= [:prevented :stopped] @calls) (str key " " shift?))))))


(deftest the-focus
  (reset-all!)
  (let [input   (js/document.createElement "input")
        left-at (atom [])]
    (.appendChild js/document.body input)
    (.addEventListener input "blur" #(swap! left-at conj (stepper/current sentence)))
    (testing "leaves the field before the sentence moves, on Tab, Shift+Tab and Enter"
      (doseq [[key shift?] [["Tab" false] ["Tab" true] ["Enter" false]]]
        (stepper/go-to! sentence 2)
        (.focus input)
        (press! {} key :shift? shift?))
      (is (= [2 2 2] @left-at)))
    (testing "stays on Escape and Backspace"
      (doseq [[key field] [["Escape" 2] ["Backspace" 2] ["Backspace" 0]]]
        (stepper/go-to! sentence field)
        (.focus input)
        (press! {:fields {} :on-backspace-exhausted (constantly nil)} key :value "")
        (is (= input js/document.activeElement) (str key " on field " field))))
    (.remove input)))


(deftest on-step-change
  (reset-all!)
  (let [on-screen (atom nil)
        seen      (atom [])
        view      (r/track! #(reset! on-screen (stepper/current sentence)))
        ;; What is on screen is read first: asking `current` renders the view.
        options   {:on-step-change         #(let [shown @on-screen]
                                              (swap! seen conj [shown %]))
                   :fields                 {}
                   :on-backspace-exhausted identity}
        from!     (fn [field key & more]
                    (stepper/go-to! sentence field)
                    (reset! seen [])
                    (apply press! options key more)
                    @seen)]
    (testing "is called with the new step, on screen, before the handler returns"
      (is (= [[2 :due-date]] (from! 1 "Tab")))
      (is (= [[0 :assignee]] (from! 1 "Tab" :shift? true)))
      (is (= [[1 :tags]] (from! 2 "Backspace" :value ""))))
    (testing "is called with nil when Tab or Shift+Tab left the sentence"
      (is (= [[nil nil]] (from! 3 "Tab")))
      (is (= [[nil nil]] (from! 0 "Tab" :shift? true))))
    (testing "is not called on Enter, Escape, or Backspace on field 0"
      (is (= [] (from! 1 "Enter")))
      (is (= [] (from! 1 "Escape")))
      (is (= [] (from! 0 "Backspace" :value ""))))
    (r/dispose! view)))
