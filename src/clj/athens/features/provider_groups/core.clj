(ns athens.features.provider-groups.core
  "The groups that the provider of single sign-on puts people in, as it said when they last
  signed in. What a group gives someone is not decided here.

  A function takes the store first. `of` takes an open next.jdbc transaction of the store
  too.

  The name of a group is a text. Two names are the same only when every character is, also
  upper and lower case."
  (:require
    [athens.features.provider-groups.impl.queries :as queries]
    [athens.lib.sqlite.core                       :as sqlite]
    [clojure.string                               :as str]
    [next.jdbc                                    :as jdbc]))


(def days
  "How many days the groups of a sign-in count. The provider says them only when someone
  signs in, so this is how long someone can keep what a group gave them after they left it."
  7)


(defn- group-name?
  [value]
  (and (string? value) (not (str/blank? value))))


(defn of
  "Returns the names of the groups that this account is in, in the order of the alphabet.
  Returns an empty vector when it is in none, and once the last `remember!` is older than
  `days`."
  [store user-uid]
  (mapv :group-name (queries/groups-of-account (sqlite/connectable store) {:user_uid user-uid})))


(defn remember!
  "Replaces the groups of an account with `groups`, a sequence of names that the provider
  just said. An empty sequence or nil leaves it in none. What is no text, or is blank, is
  left out. Returns nil."
  [store user-uid groups]
  (jdbc/with-transaction [tx (:datasource store)]
                         (queries/delete-groups-of-account! tx {:user_uid user-uid})
                         (doseq [group (distinct (filter group-name? groups))]
                           (queries/insert-account-group! tx {:user_uid   user-uid
                                                              :group_name group
                                                              :days       days})))
  nil)


(defn configure!
  "Takes over what the configuration says, for when the server starts. Returns nil.

  - `:on?` says whether groups are used. When they are not, every account is in none.
  - `:admin-group` names the group whose people are admins, for as long as they are in it.
    Nil and a blank text name none."
  [store {:keys [on? admin-group]}]
  (jdbc/with-transaction [tx (:datasource store)]
                         (when-not on?
                           (queries/delete-all-account-groups! tx {}))
                         (queries/delete-admin-group! tx {})
                         (when (group-name? admin-group)
                           (queries/insert-admin-group! tx {:group_name admin-group})))
  nil)
