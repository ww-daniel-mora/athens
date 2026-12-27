(ns athens.common.utils
  "Athens Common Utilities.
  Shared between CLJ and CLJS."
  (:require
    [athens.lib.logging.core :as log])
  #?(:cljs
     (:require-macros
       [athens.common.utils]))
  #?(:clj
     (:import
       (java.util
         Date))))


(defn now-ts
  []
  #?(:clj  (.getTime (Date.))
     :cljs (.getTime (js/Date.))))


(defn now-ms
  "Milliseconds on a clock that only moves forward. Subtract two readings to
  get the time between them; one reading alone means nothing."
  []
  #?(:clj  (/ (System/nanoTime) 1e6)
     :cljs (js/performance.now)))


(defn gen-block-uid
  "Generates new `:block/uid`."
  []
  (subs (str (random-uuid)) 27))


(defn gen-event-id
  []
  (random-uuid))


(defn log-time-since
  "Logs `prefix` and the time since `start`, a reading of `now-ms`."
  [prefix start]
  (log/info prefix (double (- (now-ms) start)) "ms"))


(defmacro log-time
  "The value of `expr`, after logging `prefix` and how long it took."
  [prefix expr]
  `(let [start# (now-ms)
         ret#   ~expr]
     (log-time-since ~prefix start#)
     ret#))


(defmacro parses-to
  [parser & tests]
  `(t/are [in# out#] (= out# (do
                               (println in#)
                               (time (~parser in#))))
     ~@tests))
