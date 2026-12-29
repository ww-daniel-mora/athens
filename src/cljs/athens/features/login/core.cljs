(ns athens.features.login.core
  "Finding out who is here, and logging out.

  When nobody is signed in, the page frame shows the login page of
  `athens.features.login.view`, which also draws your card in Settings."
  (:require
    [athens.features.login.impl.events :as events]))


(defn check
  "Returns the event that asks the server who is signed in. When someone is, it opens
  Athens with `server`, the map that `athens.features.sync.core/connect` takes. When
  nobody is, or the server does not answer, it shows the login page."
  [server]
  [::events/check server])


(defn check-again
  "Returns the event that asks again who is signed in, for when the connection fails.
  When someone still is, it dispatches the event `then`, or nothing for nil. Otherwise it
  shows the login page."
  [then]
  [::events/check-again then])


(defn log-out
  "Returns the event that logs out and then shows the login page. When edits would be
  lost, the browser asks first."
  []
  [::events/log-out])
