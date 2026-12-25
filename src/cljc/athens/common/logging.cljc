(ns athens.common.logging
  "Athens logging for both clj & cljs.

  In clj this is clojure.tools.logging. In cljs it is Telemere, whose signals
  also reach athens.telemetry: its breadcrumbs, and for warnings and errors the
  server's log (docs/adr/0006). So never put what people wrote in a message of
  level info or above; name the thing by its id.

  These are macros so that a message is only built when its level is enabled.
  Many debug messages print whole transactions."
  (:require
    [clojure.string :as str]
    #?(:clj  [clojure.tools.logging]
       :cljs [taoensso.telemere]))
  #?(:cljs
     (:require-macros
       [athens.common.logging])))


(defn args->msg
  "Joins args into one message: strings as they are, everything else printed."
  [args]
  (str/join " " (map #(if (string? %) % (pr-str %)) args)))


(defmacro error
  [& args]
  (if (:ns &env)
    `(taoensso.telemere/log! :error (args->msg [~@args]))
    `(clojure.tools.logging/error ~@args)))


(defmacro warn
  [& args]
  (if (:ns &env)
    `(taoensso.telemere/log! :warn (args->msg [~@args]))
    `(clojure.tools.logging/warn ~@args)))


(defmacro info
  [& args]
  (if (:ns &env)
    `(taoensso.telemere/log! :info (args->msg [~@args]))
    `(clojure.tools.logging/info ~@args)))


(defmacro debug
  [& args]
  (if (:ns &env)
    `(taoensso.telemere/log! :debug (args->msg [~@args]))
    `(clojure.tools.logging/debug ~@args)))
