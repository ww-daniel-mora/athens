(ns athens.common.logging
  "Athens logging for both clj & cljs.

  The :cljs side delegates to Telemere (taoensso.telemere) rather than
  raw js/console.* - Telemere auto-registers a :default/console handler
  at namespace load (see its own impl/on-init), so console output keeps
  working with no extra wiring, while every OTHER handler registered
  against it (athens.telemetry's breadcrumb buffer and HTTP-telemetry
  handler, see docs/adr/0006) also receives the exact same signal for
  free - warn/error/debug/info call sites across the codebase are
  unchanged, only this namespace's own implementation changed."
  #?(:clj
     (:require
       [clojure.tools.logging :as log])
     :cljs
     (:require
       [clojure.string      :as str]
       [taoensso.telemere   :as tel])))


#?(:cljs
   (defn- args->msg
     "Telemere's :msg is a single value, not N variadic args the way
     js/console.* took them - joins heterogeneous args (strings kept
     as-is, everything else pr-str'd) into one line, matching what
     console output already looked like for most existing multi-arg
     call sites."
     [args]
     (str/join " " (map #(if (string? %) % (pr-str %)) args))))


#?(:clj (defmacro error
          [& args]
          `(log/error ~@args))
   :cljs (defn error
           [& args]
           (tel/log! :error (args->msg args))))


#?(:clj (defmacro warn
          [& args]
          `(log/warn ~@args))
   :cljs (defn warn
           [& args]
           (tel/log! :warn (args->msg args))))


#?(:clj (defmacro info
          [& args]
          `(log/info ~@args))
   :cljs (defn info
           [& args]
           (tel/log! :info (args->msg args))))


#?(:clj (defmacro debug
          [& args]
          `(log/debug ~@args))
   :cljs (defn debug
           [& args]
           (tel/log! :debug (args->msg args))))
