(ns athens.features.graph-access.core
  "Which graphs there are, and who is in them.

  A function takes the store first. `join-first!` takes an open next.jdbc transaction of
  the store instead.

  A graph is a map with these keys:

  - `:graph/uid`
  - `:graph/name`, a text of 1 to 60 characters
  - `:graph/color`, one of `colors`
  - `:graph/role`, the role of the account that asks, `:owner` or `:member`
  - `:graph/created-at`, an instant in UTC as ISO 8601 text
  - `:graph/people`, as `people` returns them

  A refusal is an ex-info with `{:refused kind}` as its data."
  (:require
    [athens.features.accounts.core             :as accounts]
    [athens.features.graph-access.impl.queries :as queries]
    [clojure.string                            :as str]
    [next.jdbc                                 :as jdbc])
  (:import
    (java.security
      SecureRandom)
    (java.time
      Instant)))


(def first-graph
  "The uid of the graph that every installation has. Its ledger is the one in the
  configuration, and everyone with an account is in it."
  "first")


(def colors
  "The colors that a graph can have."
  [:blue :purple :green :red :teal :brown])


(defn- fail!
  [kind message]
  (throw (ex-info message {:refused kind})))


(defn- people-of
  [db graph-uid]
  (mapv (fn [row]
          {:user/uid          (:user-uid row)
           :user/display-name (:display-name row)})
        (queries/people-of-graph db {:graph_uid graph-uid})))


(defn- ->graph
  [db {:keys [graph-uid] :as row}]
  {:graph/uid        graph-uid
   :graph/name       (:name row)
   :graph/color      (keyword (:color row))
   :graph/role       (keyword (:role row))
   :graph/created-at (:created-at row)
   :graph/people     (people-of db graph-uid)})


(defn- row-of-member
  [db graph-uid user-uid]
  (queries/graph-of-member db {:graph_uid graph-uid :user_uid user-uid}))


(defn- require-graph!
  [db graph-uid user-uid]
  (or (row-of-member db graph-uid user-uid)
      (fail! :not-found "There is no such graph.")))


(defn ledger
  "Returns where a graph is kept, as `{:ledger ledger}` with nil for the first graph.
  Returns nil when the account is not active or not in the graph. Returns nil too when
  there is no such graph, so that nobody can tell which it is."
  [store graph-uid user-uid]
  (some-> (row-of-member (:datasource store) graph-uid user-uid)
          (select-keys [:ledger])))


(defn in?
  "Checks whether this account is active and in the graph. Looks it up each time."
  [store graph-uid user-uid]
  (some? (ledger store graph-uid user-uid)))


(defn people
  "Returns who is in a graph, by display name, for someone who is in it. Each is a map
  with `:user/uid` and `:user/display-name`. Accounts that were taken away are left out.

  Refuses with `:not-found` as `ledger` returns nil."
  [store graph-uid user-uid]
  (jdbc/with-transaction [tx (:datasource store)]
                         (require-graph! tx graph-uid user-uid)
                         (people-of tx graph-uid)))


(defn mine
  "Returns the graphs that this account is in, the oldest first. Returns an empty vector
  when it is in none. Refuses with `:not-active` an account that is unknown or taken away."
  [store user-uid]
  (jdbc/with-transaction [tx (:datasource store)]
                         (accounts/require-active! tx user-uid)
                         (mapv #(->graph tx %) (queries/graphs-of-member tx {:user_uid user-uid}))))


(defn- require-name
  [graph-name]
  (let [graph-name (some-> graph-name str/trim)]
    (when-not (<= 1 (count graph-name) 60)
      (fail! :invalid-graph-name "A graph needs a name of 1 to 60 characters."))
    graph-name))


(defn- require-color
  [color]
  (or (some #{(keyword color)} colors)
      (fail! :invalid-graph-color "A graph cannot have this color.")))


(def ^:private uid-letters "abcdefghijkmnpqrstuvwxyz23456789")


(defn- new-uid
  "Part of the address of a graph, so it says nothing about it and cannot be guessed."
  []
  (let [random (SecureRandom.)]
    (apply str (repeatedly 12 #(nth uid-letters (.nextInt random (count uid-letters)))))))


(defn make!
  "Makes a graph that only this account is in, as its owner, and returns it. `:name` is
  text, and spaces at its ends are cut off. `:color` names one of `colors`, as a keyword
  or as text.

  `first-ledger` is the ledger of the first graph. The ledger of the new graph is named
  after it, and the name is kept, as the configuration can change. The ledger itself is
  not made here.

  Refuses with `:not-active`, `:invalid-graph-name` or `:invalid-graph-color`."
  [store user-uid first-ledger {:keys [color] graph-name :name}]
  (jdbc/with-transaction [tx (:datasource store)]
                         (accounts/require-active! tx user-uid)
                         (let [graph-uid (new-uid)
                               timestamp (str (Instant/now))]
                           (queries/insert-graph! tx {:graph_uid graph-uid
                                                      :name      (require-name graph-name)
                                                      :color     (name (require-color color))
                                                      :ledger    (str first-ledger "-graph-" graph-uid)
                                                      :now       timestamp})
                           (queries/insert-graph-member! tx {:graph_uid graph-uid
                                                             :user_uid  user-uid
                                                             :role      "owner"
                                                             :now       timestamp})
                           (->graph tx (require-graph! tx graph-uid user-uid)))))


(defn change!
  "Changes the `:name`, the `:color`, or both, of a graph, and returns it. A key that is
  nil or missing stays as it is. Both are as `make!` takes them.

  Only an owner of the graph can. Refuses with `:not-found` as `people` does, with
  `:owner-required`, `:invalid-graph-name` or `:invalid-graph-color`."
  [store user-uid graph-uid {:keys [color] graph-name :name}]
  (jdbc/with-transaction [tx (:datasource store)]
                         (let [graph (require-graph! tx graph-uid user-uid)]
                           (when-not (= "owner" (:role graph))
                             (fail! :owner-required "Only an owner of a graph can change it."))
                           (queries/update-graph!
                             tx {:graph_uid graph-uid
                                 :name      (if (some? graph-name) (require-name graph-name) (:name graph))
                                 :color     (if (some? color) (name (require-color color)) (:color graph))})
                           (->graph tx (require-graph! tx graph-uid user-uid)))))


(defn join-first!
  "Puts a new account in the first graph, an admin as an owner of it and anyone else as a
  member. `account` is as `athens.features.accounts.core` describes it. Needs a
  transaction. Returns nil."
  [tx {:user/keys [uid role created-at]}]
  (queries/insert-graph-member! tx {:graph_uid first-graph
                                    :user_uid  uid
                                    :role      (if (= :admin role) "owner" "member")
                                    :now       created-at})
  nil)
