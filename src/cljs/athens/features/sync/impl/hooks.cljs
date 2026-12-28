(ns ^:no-doc athens.features.sync.impl.hooks
  "Who hears what the server says and what happens to the connection.")


;; By `[:message type]` and `[:change what]`, the one function that hears it.
(defonce ^:private hearers (atom {}))


(defn- hear!
  [k f]
  (swap! hearers assoc k f)
  nil)


(defn- ask
  [k x]
  (when-let [f (get @hearers k)]
    (f x)))


(defn on-message!
  "See `athens.features.sync.core/on-message!`."
  [type f]
  (hear! [:message type] f))


(defn on-change!
  "See `athens.features.sync.core/on-change!`."
  [what f]
  (hear! [:change what] f))


(defn message
  "The events that the hearer of this type of message returns for `args`."
  [type args]
  (ask [:message type] args))


(defn changed
  "The events that the hearer of `what` returns for `data`."
  [what data]
  (ask [:change what] data))
