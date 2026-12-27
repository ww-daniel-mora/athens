(ns athens.telemetry-test
  (:require
    [athens.common.telemetry-limits :as limits]
    [athens.common.tracing    :as tracing]
    [athens.event-correlation :as event-correlation]
    [athens.lib.logging.core  :as log]
    [athens.telemetry         :as telemetry]
    [cljs.test                :refer-macros [deftest is testing use-fixtures]]
    [taoensso.telemere        :as tel]))


(defn- reset-state!
  []
  (reset! telemetry/breadcrumbs [])
  (reset! telemetry/pending [])
  (reset! event-correlation/in-flight []))


(use-fixtures :each {:before reset-state! :after reset-state!})


(deftest safe-str-never-throws-test
  (testing "strings pass through unchanged"
    (is (= "hello" (telemetry/safe-str "hello"))))
  (testing "non-strings are pr-str'd"
    (is (= "42" (telemetry/safe-str 42)))
    (is (= "{:a 1}" (telemetry/safe-str {:a 1}))))
  (testing "a value whose printing throws still returns a string, not an exception"
    (let [poison (reify IPrintWithWriter
                   (-pr-writer [_ _ _] (throw (js/Error. "boom"))))]
      (is (= "<unstringifiable>" (telemetry/safe-str poison))))))


(deftest breadcrumb-ring-buffer-bounds-test
  (testing "stays within max-breadcrumbs, dropping the oldest first"
    (dotimes [i (+ limits/max-breadcrumbs 5)]
      (telemetry/breadcrumb-handler {:level :debug :msg_ (delay (str "line " i))}))
    (is (= limits/max-breadcrumbs (count @telemetry/breadcrumbs)))
    (is (= "debug: line 5" (first @telemetry/breadcrumbs))
        "the oldest 5 were pushed out, first surviving one is line 5")
    (is (= (str "debug: line " (dec (+ limits/max-breadcrumbs 5))) (last @telemetry/breadcrumbs)))))


(deftest breadcrumb-handler-never-throws-on-a-bad-signal-test
  (testing "a signal whose :msg_ itself throws when forced doesn't crash the handler"
    (telemetry/breadcrumb-handler {:level :warn :msg_ (delay (throw (js/Error. "forced failure")))})
    (is (empty? @telemetry/breadcrumbs)
        "the handler caught its own failure rather than adding a broken entry")))


(deftest logging-builds-messages-only-when-they-are-wanted-test
  (let [built (atom 0)]
    (log/debug "expensive" (swap! built inc))
    (is (zero? @built))))


(deftest breadcrumbs-hold-no-graph-content-test
  (tel/add-handler! ::breadcrumbs telemetry/breadcrumb-handler {:async nil})
  (tracing/span ::edit
    [:block/string "private words"])
  (tel/remove-handler! ::breadcrumbs)
  (is (= 1 (count @telemetry/breadcrumbs)))
  (is (re-matches #"info: :athens.telemetry-test/edit [\d.]+ms" (first @telemetry/breadcrumbs))))


(deftest http-handler-accumulates-into-pending-test
  (testing "warn/error signals accumulate into the pending batch"
    (telemetry/http-telemetry-handler {:level :error :msg_ (delay "first")})
    (telemetry/http-telemetry-handler {:level :warn :msg_ (delay "second")})
    (is (= 2 (count @telemetry/pending)))
    (is (= "first" (:message (first @telemetry/pending))))
    (is (= "error" (:level (first @telemetry/pending))))))


(deftest http-handler-batch-is-bounded-test
  (testing "the pending batch never exceeds max-batch-size, even under a burst"
    (dotimes [i (+ limits/max-entries 10)]
      (telemetry/http-telemetry-handler {:level :error :msg_ (delay (str "e" i))}))
    (is (= limits/max-entries (count @telemetry/pending)))))


(deftest http-handler-entry-includes-current-breadcrumbs-test
  (testing "an entry captures whatever breadcrumbs exist at the moment it's built"
    (telemetry/breadcrumb-handler {:level :debug :msg_ (delay "context line")})
    (telemetry/http-telemetry-handler {:level :error :msg_ (delay "boom")})
    (is (= ["debug: context line"] (:breadcrumbs (first @telemetry/pending))))))


(deftest http-handler-entry-includes-in-flight-event-id-test
  (testing "an entry captures (event-correlation/current) at build time, so a
            warn/error fired while an :op/atomic is in flight can be
            correlated with the backend's own MDC-tagged log lines for the
            same event-id - see docs/adr/0007"
    (event-correlation/track! "event-1")
    (telemetry/http-telemetry-handler {:level :error :msg_ (delay "boom")})
    (is (= "event-1" (:event-id (last @telemetry/pending))))
    (event-correlation/untrack! "event-1"))
  (testing "no event in flight - :event-id is absent, not an exception"
    (telemetry/http-telemetry-handler {:level :error :msg_ (delay "boom")})
    (is (nil? (:event-id (last @telemetry/pending))))))


(deftest the-server-gets-the-text-of-an-exception-test
  (tel/add-handler! ::sent telemetry/http-telemetry-handler {:async nil :min-level :warn})
  (tel/add-handler! ::breadcrumbs telemetry/breadcrumb-handler {:async nil})
  (log/error (ex-info "No such block" {:block/uid "a1b2c3"}) "Undo")
  (log/warn (js/Error. "boom") "Redo" :now)
  (log/error (ex-info "alone" {}))
  (log/warn "Unexpected KaTeX error" (js/Error. "later"))
  (tel/remove-handler! ::sent)
  (tel/remove-handler! ::breadcrumbs)
  (testing "as the start of the message"
    (is (= ["#error {:message \"No such block\", :data {:block/uid \"a1b2c3\"}} Undo"
            "#object[Error Error: boom] Redo :now"
            "#error {:message \"alone\", :data {}}"
            "Unexpected KaTeX error #object[Error Error: later]"]
           (mapv :message @telemetry/pending))))
  (testing "and of its breadcrumb"
    (is (= ["error: #error {:message \"No such block\", :data {:block/uid \"a1b2c3\"}} Undo"
            "warn: #object[Error Error: boom] Redo :now"
            "error: #error {:message \"alone\", :data {}}"
            "warn: Unexpected KaTeX error #object[Error Error: later]"]
           @telemetry/breadcrumbs))))


(deftest the-server-gets-no-exception-of-a-signal-that-nobody-logged-test
  (testing "Telemere reports a failing handler with a signal of its own, and its message goes alone"
    (telemetry/http-telemetry-handler {:kind :error :level :error :error (js/Error. "boom") :msg_ (delay "Handler failed")})
    (is (= ["Handler failed"] (mapv :message @telemetry/pending)))))
