(ns athens.lib.logging.core-test
  (:require
    [athens.lib.logging.core :as log]
    [clojure.test            :refer [deftest is testing]]
    #?@(:clj  [[clojure.tools.logging :as tools]
               [clojure.tools.logging.test :as tools-test]]
        :cljs [[taoensso.telemere :as tel]])))


(def ^:private levels [:debug :info :warn :error :fatal])


(defn- written
  "Calls `f` with the levels from `lowest` up switched on. Returns what it wrote,
  as vectors of level, message and exception."
  [lowest f]
  #?(:clj  (let [on?     (set (drop-while #(not= lowest %) levels))
                 entries (tools-test/atomic-log tools-test/->LogEntry)]
             (binding [tools-test/*stateful-log* entries
                       tools/*logger-factory*    (tools-test/logger-factory entries (fn [_ level] (contains? on? level)))]
               (f)
               (mapv (juxt :level :message :throwable) (tools-test/the-log))))
     :cljs (let [signals (atom [])]
             (tel/add-handler! ::written
                               (fn
                                 ([])
                                 ([{:keys [level msg_ error]}] (swap! signals conj [level (force msg_) error])))
                               {:async nil :min-level nil})
             (tel/with-min-level lowest (f))
             (tel/remove-handler! ::written)
             @signals)))


(defn- stack-trace?
  [exception]
  #?(:clj  (pos? (count (.getStackTrace ^Throwable exception)))
     :cljs (string? (.-stack exception))))


(def ^:private exceptions
  [(ex-info "No such block" {:block/uid "a1b2c3d4e"})
   #?(:clj  (IllegalStateException. "closed")
      :cljs (js/TypeError. "closed"))])


;; Each level has its own macro, so each shape of a call is written out for each.
;; `n` counts how often the parts of a message are worked out.

(def ^:private calls
  {:debug {:lone         (fn [a] (log/debug a))
           :parts        (fn [a b c] (log/debug a b c))
           :counted      (fn [n] (log/debug (swap! n inc)))
           :counted-text (fn [n] (log/debug "count" (swap! n inc)))
           :counted-rest (fn [a n] (log/debug a (swap! n inc)))
           :text         (fn [] (log/debug "Opening the op log"))}
   :info  {:lone         (fn [a] (log/info a))
           :parts        (fn [a b c] (log/info a b c))
           :counted      (fn [n] (log/info (swap! n inc)))
           :counted-text (fn [n] (log/info "count" (swap! n inc)))
           :counted-rest (fn [a n] (log/info a (swap! n inc)))
           :text         (fn [] (log/info "Opening the op log"))}
   :warn  {:lone         (fn [a] (log/warn a))
           :parts        (fn [a b c] (log/warn a b c))
           :counted      (fn [n] (log/warn (swap! n inc)))
           :counted-text (fn [n] (log/warn "count" (swap! n inc)))
           :counted-rest (fn [a n] (log/warn a (swap! n inc)))
           :text         (fn [] (log/warn "Opening the op log"))}
   :error {:lone         (fn [a] (log/error a))
           :parts        (fn [a b c] (log/error a b c))
           :counted      (fn [n] (log/error (swap! n inc)))
           :counted-text (fn [n] (log/error "count" (swap! n inc)))
           :counted-rest (fn [a n] (log/error a (swap! n inc)))
           :text         (fn [] (log/error "Opening the op log"))}})


(defn- check-writing
  [level]
  (let [{:keys [lone parts counted counted-text counted-rest text]} (calls level)
        above (second (drop-while #(not= level %) levels))]
    (testing "writes one message at that level, its parts joined with spaces"
      (is (= [[level "Opening the op log" nil]] (written :debug text)))
      (is (= [[level "7" nil]] (written :debug #(lone 7))))
      (is (= [[level "snapshot at 42" nil]] (written :debug #(parts "snapshot" "at" 42))))
      (is (= [[level ":event/id 7 9" nil]] (written :debug #(parts :event/id 7 9)))))
    (testing "writes nil as nil, and any other part as Clojure prints it"
      (is (= [[level "nil" nil]] (written :debug #(lone nil))))
      (is (= [[level "saved nil nil" nil]] (written :debug #(parts "saved" nil nil))))
      (doseq [[value printed] {{:uid "a1b2" :order nil}  #?(:clj "{:uid a1b2, :order nil}" :cljs "{:uid \"a1b2\", :order nil}")
                               ["a1b2" [nil :last]]       #?(:clj "[a1b2 [nil :last]]" :cljs "[\"a1b2\" [nil :last]]")}]
        (is (= [[level printed nil]] (written :debug #(lone value))))
        (is (= [[level (str "moved " printed " 3") nil]] (written :debug #(parts "moved" value 3))))))
    (testing "puts the message together only when the level is switched on"
      (doseq [call [counted counted-text #(counted-rest "count" %) #(counted-rest (first exceptions) %)]]
        (let [n (atom 0)]
          (is (= [] (written above #(call n))))
          (is (zero? @n))
          (is (= 1 (count (written level #(call n)))))
          (is (= 1 @n)))))
    (testing "keeps an exception given first, with its stack trace, and the rest is the message"
      (doseq [exception exceptions
              [call message] [[#(lone exception) ""]
                              [#(parts exception "Undo" 3) "Undo 3"]
                              [#(parts exception :redo "failed") ":redo failed"]]]
        (let [[[_ written-message kept] :as entries] (written :debug call)]
          (is (= 1 (count entries)))
          (is (= message written-message))
          (is (identical? exception kept))
          (is (stack-trace? kept)))))
    (testing "keeps no exception that is not given first"
      (let [[[_ message kept]] (written :debug #(parts "Unexpected" "error" (first exceptions)))]
        (is (nil? kept))
        (is (re-find #"(?s)^Unexpected error .*No such block" message))))))


(deftest writing-a-debug-message
  (check-writing :debug))


(deftest writing-an-info-message
  (check-writing :info))


(deftest writing-a-warning
  (check-writing :warn))


(deftest writing-an-error
  (check-writing :error))
