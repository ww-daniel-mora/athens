(ns athens.lib.sqlite.core
  "What code that keeps something in a SQLite file with next.jdbc needs.

  A store is a map or record with the data source of the file at `:datasource`.

  A refusal is an ex-info with `{:refused kind}` as its data."
  (:require
    [clojure.string :as str])
  (:import
    (org.sqlite
      SQLiteException)))


(defn connectable
  "Returns what next.jdbc runs a statement on: the `:datasource` of a store, or `source`
  itself, such as an open transaction. A statement on a transaction belongs to it."
  [source]
  (or (:datasource source) source))


(defn changed?
  "Checks whether a statement changed a row. `result` is a number of rows, a map with
  `:next.jdbc/update-count` or `:update-count`, or a sequence of these. Returns false for
  nil and for anything else."
  [result]
  (cond
    (number? result)     (pos? result)
    (map? result)        (pos? (long (or (:next.jdbc/update-count result)
                                         (:update-count result)
                                         0)))
    (sequential? result) (boolean (some changed? result))
    :else                false))


(defmacro refusing-conflicts
  "Runs `body` and returns its value. When the database refuses a statement because of a
  constraint, such as a unique column, refuses with `:conflict` instead. The cause of the
  refusal is the exception of `body`. Every other exception is thrown as it is."
  [& body]
  `(try
     ~@body
     (catch Exception ex#
       (if (some (fn [cause#]
                   (and (instance? SQLiteException cause#)
                        (str/starts-with?
                          (some-> ^SQLiteException cause# .getResultCode .name)
                          "SQLITE_CONSTRAINT")))
                 (take-while some? (iterate ex-cause ex#)))
         (throw (ex-info "The requested account, identity, or invitation conflicts with existing state."
                         {:refused :conflict}
                         ex#))
         (throw ex#)))))
