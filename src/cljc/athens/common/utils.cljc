(ns athens.common.utils
  "Athens Common Utilities.
  Shared between CLJ and CLJS."
  (:require
    [athens.common.logging :as log])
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


(defn uuid->string
  "Useful for printing and to get around how cljs transit uuids are not uuids
  (see https://github.com/cognitect/transit-cljs/issues/41).
  It would be less characters to just type `str` instead of this fn, especially
  with a namespace, but forgetting to convert uuids at all is a common error,
  so having a dedicated fn helps us keep it in mind."
  [uuid]
  (str uuid))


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
