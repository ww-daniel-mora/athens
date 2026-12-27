(ns athens.lib.logging.core
  "Writes log messages on the server and in the browser.

  `debug`, `info`, `warn` and `error` take the parts of one message and join
  them with spaces. A text is written as it is, and nil as `nil`. Any other part
  is printed as Clojure prints it. The browser keeps the quotes of a text inside
  a map or a list, and the server leaves them out.

  From `info` up, a message names things by id and never holds what people
  wrote. Warnings and errors of the browser also reach the server's log. The
  text and the data of an exception are written too, so the same goes for them."
  (:require
    #?@(:clj  [[clojure.tools.logging]]
        :cljs [[athens.lib.logging.impl]
               [taoensso.telemere]]))
  #?(:cljs
     (:require-macros
       [athens.lib.logging.core])))


(defn- emit
  "The code that a macro of this namespace expands to."
  [env level args]
  (if (:ns env)
    `(taoensso.telemere/log!
       {:level ~level
        :let   [[exception# parts#] (athens.lib.logging.impl/split-exception [~@args])]
        :error exception#}
       (athens.lib.logging.impl/args->msg parts#))
    (let [write      (symbol "clojure.tools.logging" (name level))
          [x & more] args]
      ;; tools.logging prints a lone argument, also when it is an exception.
      (if (and (seq args) (empty? more) (not (string? x)))
        `(when (clojure.tools.logging/enabled? ~level)
           (let [x# ~x]
             (if (instance? Throwable x#)
               (~write x# "")
               (~write x#))))
        `(~write ~@args)))))


(defmacro debug
  "Writes one message at the debug level. The message is only put together when
  that level is switched on. An exception given first is kept as an exception,
  with its stack trace, and the rest is the message."
  [& args]
  (emit &env :debug args))


(defmacro info
  "Writes one message at the info level. The message is only put together when
  that level is switched on. An exception given first is kept as an exception,
  with its stack trace, and the rest is the message."
  [& args]
  (emit &env :info args))


(defmacro warn
  "Writes one message at the warn level. The message is only put together when
  that level is switched on. An exception given first is kept as an exception,
  with its stack trace, and the rest is the message."
  [& args]
  (emit &env :warn args))


(defmacro error
  "Writes one message at the error level. The message is only put together when
  that level is switched on. An exception given first is kept as an exception,
  with its stack trace, and the rest is the message."
  [& args]
  (emit &env :error args))
