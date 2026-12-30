(ns ^:no-doc athens.features.provisioning.impl.refusal
  "Refusals in the words of `athens.lib.scim.core`."
  (:require
    [athens.lib.sqlite.core :as sqlite])
  (:import
    (clojure.lang
      ExceptionInfo)))


(defn fail!
  [kind message]
  (throw (ex-info message {:scim/refused kind})))


(defmacro translated
  "Runs `body`. What a library of Athens refuses in it becomes a refusal for the directory."
  [& body]
  `(try
     (sqlite/refusing-conflicts ~@body)
     (catch ExceptionInfo ex#
       (case (:refused (ex-data ex#))
         nil       (throw ex#)
         :conflict (fail! :taken "Another one here has this name, address or id already.")
         (fail! :invalid (ex-message ex#))))))


(defn each
  "Calls `f` with each of `things`. A refusal stops only what it is about. Returns them, each
  with the `:external-id` that `id-of` gives, and `:why`."
  [things id-of f]
  (into []
        (keep (fn [thing]
                (try
                  (translated (f thing))
                  nil
                  (catch ExceptionInfo ex
                    (if (:scim/refused (ex-data ex))
                      {:external-id (id-of thing) :why (ex-message ex)}
                      (throw ex))))))
        things))
