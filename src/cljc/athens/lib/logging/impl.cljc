(ns ^:no-doc athens.lib.logging.impl
  "What the code that the logging macros expand to calls in the browser."
  (:require
    [clojure.string :as str]))


(defn args->msg
  "Joins args into one message: strings as they are, everything else printed."
  [args]
  (str/join " " (map #(if (string? %) % (pr-str %)) args)))


(defn split-exception
  "Returns the exception that args start with, or nil, and the args of the message."
  [args]
  (if (instance? #?(:clj Throwable :cljs js/Error) (first args))
    [(first args) (rest args)]
    [nil args]))
