(ns athens.features.login.core
  "Finding out who is here, and logging out.

  When nobody is signed in, the page frame shows the login page of
  `athens.features.login.view`, which also draws your card in Settings. It shows it too
  when the server stops accepting the login while the page is open."
  (:require
    [athens.features.login.impl.events :as events]))


(defn check
  "Returns the event that asks the server who is signed in. When someone is, it connects
  to `server`, the map that `athens.features.sync.core/connect` takes, and loads the
  graphs and the people. When nobody is, or the server does not answer, it shows the login
  page. It says once what single sign-on answered, if the browser comes from there.

  When the last login in this browser was with single sign-on and ended by itself, it goes
  there first, once. Whoever is still logged in there comes back to the same place."
  [server]
  [::events/check server])


(defn check-again
  "Returns the event that asks again who is signed in, for when the connection fails.
  When someone still is, it dispatches the event `then`, or nothing for nil. Otherwise it
  shows the login page."
  [then]
  [::events/check-again then])


(defn refresh
  "Returns the event that asks again who is signed in and what this Athens offers, such as
  the name of its language model. The page keeps what it knows when the server does not
  answer."
  []
  [::events/refresh])


(defn log-out
  "Returns the event that logs out, ends the connection and shows the login page, also
  when the server does not answer. When edits would be lost, the browser asks first."
  []
  [::events/log-out])
