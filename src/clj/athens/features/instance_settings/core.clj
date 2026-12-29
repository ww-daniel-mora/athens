(ns athens.features.instance-settings.core
  "Which parts of Athens are switched on, for everyone who uses it.

  A function takes the store first. The parts are `:queries`, `:reactions`,
  `:notifications`, `:properties`, `:cover-photo` and `:comments`. The answer is a map with
  each of them as a key, and true or false as its value.

  A refusal is an ex-info with `{:refused kind}` as its data."
  (:require
    [athens.features.accounts.core                  :as accounts]
    [athens.features.instance-settings.impl.queries :as queries]
    [athens.lib.sqlite.core                         :as sqlite]
    [next.jdbc                                      :as jdbc]))


(def ^:private part-names [:queries :reactions :notifications :properties :cover-photo :comments])


(defn parts
  "Returns which parts are switched on. Every part of a new store is off. It does not ask
  who wants to know, so the caller shows it only to someone who is signed in."
  [store]
  (let [row (queries/instance-features (sqlite/connectable store) {})]
    (into {} (map (fn [k] [k (= 1 (get row k))])) part-names)))


(defn switch!
  "Switches parts on or off and returns all of them, as `parts` does. `changes` is a map
  from parts to true or false. A part that it does not name stays as it is, and a name that
  is no part is ignored.

  Only an admin can. Refuses with `:not-active` or `:admin-required`, as
  `accounts/require-admin!` does."
  [store actor-uid changes]
  (jdbc/with-transaction [tx (:datasource store)]
                         (accounts/require-admin! tx actor-uid)
                         (let [merged (merge (parts tx) (select-keys changes part-names))]
                           ;; The columns have underscores, and the keys of a row dashes.
                           (queries/update-instance-features!
                             tx {:queries       (if (:queries merged) 1 0)
                                 :reactions     (if (:reactions merged) 1 0)
                                 :notifications (if (:notifications merged) 1 0)
                                 :properties    (if (:properties merged) 1 0)
                                 :cover_photo   (if (:cover-photo merged) 1 0)
                                 :comments      (if (:comments merged) 1 0)})
                           merged)))
