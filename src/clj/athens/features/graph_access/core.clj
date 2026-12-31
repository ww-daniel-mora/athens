(ns athens.features.graph-access.core
  "Which graphs there are, who is in them, and what the agents of each person may do there.

  A function takes the store first. `join!`, `require-owner!` and `delete!` take an open
  next.jdbc transaction of the store instead.

  A graph is a map with these keys:

  - `:graph/uid`
  - `:graph/name`, a text of 1 to 60 characters
  - `:graph/color`, one of `colors`
  - `:graph/role`, the role of the account that asks, `:owner` or `:member`
  - `:graph/agent-access`, what the agents of the account that asks may do in it, `:none`,
    `:read` or `:write`. `:write` includes `:read`.
  - `:graph/created-at`, an instant in UTC as ISO 8601 text
  - `:graph/people`, as `people` returns them, each also with their `:graph/role`

  For an owner it has these keys too:

  - `:graph/groups`, the groups that may use it, by name. Each is a map with `:group/uid`,
    `:group/name`, and `:group/people`, how many active accounts are in the group.
  - `:graph/from-groups` in each of `:graph/people`, the names of those groups that the
    person is in

  Someone is in a graph when an owner added them, or when a group they are in may use it,
  as `athens.features.provider-groups.core/of` says at that moment. Through a group alone
  they are a member.

  A graph has at least one owner. Only taking an account away can leave it without one.

  A deleted graph is like one that never was, for everyone and every function here but
  `to-erase` and `erased!`. Its uid is not used again.

  A refusal is an ex-info with `{:refused kind}` as its data."
  (:require
    [athens.features.accounts.core             :as accounts]
    [athens.features.graph-access.impl.queries :as queries]
    [athens.features.provider-groups.core      :as provider-groups]
    [athens.lib.sqlite.core                    :as sqlite]
    [clojure.string                            :as str]
    [next.jdbc                                 :as jdbc])
  (:import
    (java.security
      SecureRandom)
    (java.time
      Instant)))


(def first-graph
  "The uid of the graph that every installation has. Its ledger is the one in the
  configuration. The first account is in it, as its owner."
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
           :user/display-name (:display-name row)
           :user/photo        (:photo-id row)
           :graph/role        (keyword (:role row))})
        (queries/people-of-graph db {:graph_uid graph-uid})))


(defn- groups-of
  [db graph-uid]
  (mapv (fn [{:keys [group-uid group-name people]}]
          {:group/uid group-uid :group/name group-name :group/people people})
        (queries/groups-of-graph db {:graph_uid graph-uid})))


(defn- groups-by-person
  "The names of the groups of a graph that each account in it is in, by its uid."
  [db graph-uid]
  (reduce (fn [found {:keys [user-uid group-name]}]
            (update found user-uid (fnil conj []) group-name))
          {}
          (queries/groups-of-people-in-graph db {:graph_uid graph-uid})))


(defn- with-groups
  [graph db]
  (let [from-groups (groups-by-person db (:graph/uid graph))]
    (-> graph
        (assoc :graph/groups (groups-of db (:graph/uid graph)))
        (update :graph/people (partial mapv #(assoc % :graph/from-groups (get from-groups (:user/uid %) [])))))))


(defn- ->graph
  [db {:keys [graph-uid role] :as row}]
  (cond-> {:graph/uid          graph-uid
           :graph/name         (:name row)
           :graph/color        (keyword (:color row))
           :graph/role         (keyword role)
           :graph/agent-access (keyword (:agent-access row))
           :graph/created-at   (:created-at row)
           :graph/people       (people-of db graph-uid)}
    (= "owner" role) (with-groups db)))


(defn- row-of-member
  [db graph-uid user-uid]
  (queries/graph-of-member db {:graph_uid graph-uid :user_uid user-uid}))


(defn- require-graph!
  [db graph-uid user-uid]
  (or (row-of-member db graph-uid user-uid)
      (fail! :not-found "There is no such graph.")))


(defn require-owner!
  "Refuses with `:not-found` whoever is not in the graph, as `ledger` returns nil, and with
  `:owner-required` whoever is in it and is no owner. Needs a transaction. Returns nil."
  [tx graph-uid user-uid]
  (when-not (= "owner" (:role (require-graph! tx graph-uid user-uid)))
    (fail! :owner-required "Only an owner of a graph can change it."))
  nil)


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


(defn agent-access
  "Returns what the agents of this account may do in the graph now, `:none`, `:read` or
  `:write`. Returns nil where `ledger` does."
  [store graph-uid user-uid]
  (some-> (row-of-member (:datasource store) graph-uid user-uid) :agent-access keyword))


(defn people
  "Returns who is in a graph, by display name, for someone who is in it. Each is a map
  with `:user/uid`, `:user/display-name`, and `:user/photo`, the id of their photo or nil, see
  `accounts/photo`. Accounts that were taken away are left out.

  Refuses with `:not-found` as `ledger` returns nil."
  [store graph-uid user-uid]
  (jdbc/with-transaction [tx (:datasource store)]
                         (require-graph! tx graph-uid user-uid)
                         (mapv #(dissoc % :graph/role) (people-of tx graph-uid))))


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


(defn- insert-member!
  "Agents could use the first graph before there were others, so there they still can.
  Someone who is in the graph through a group keeps what they let their agents do."
  [tx graph-uid user-uid role timestamp]
  (queries/insert-graph-member! tx {:graph_uid    graph-uid
                                    :user_uid     user-uid
                                    :role         (name role)
                                    :agent_access (or (:agent-access (row-of-member tx graph-uid user-uid))
                                                      (if (= first-graph graph-uid) "write" "none"))
                                    :now          timestamp}))


(defn- by-hand?
  [row]
  (= 1 (:by-hand row)))


(defn make!
  "Makes a graph that only this account is in, as its owner, and returns it. No agent may
  use it. `:name` is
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
                           (insert-member! tx graph-uid user-uid :owner timestamp)
                           (->graph tx (require-graph! tx graph-uid user-uid)))))


(defn change!
  "Changes the `:name`, the `:color`, or both, of a graph, and returns it. A key that is
  nil or missing stays as it is. Both are as `make!` takes them.

  Only an owner of the graph can. Refuses as `require-owner!` does, and with
  `:invalid-graph-name` or `:invalid-graph-color`."
  [store user-uid graph-uid {:keys [color] graph-name :name}]
  (jdbc/with-transaction [tx (:datasource store)]
                         (require-owner! tx graph-uid user-uid)
                         (let [graph (require-graph! tx graph-uid user-uid)]
                           (queries/update-graph!
                             tx {:graph_uid graph-uid
                                 :name      (if (some? graph-name) (require-name graph-name) (:name graph))
                                 :color     (if (some? color) (name (require-color color)) (:color graph))})
                           (->graph tx (require-graph! tx graph-uid user-uid)))))


(defn let-agents!
  "Says what the agents of this account may do in a graph from now on, `:none`, `:read` or
  `:write`, as a keyword or as text, and returns the graph. It is about all agents and
  tokens of the account, and about nobody else's.

  Refuses with `:not-found` as `people` does, and with `:invalid-agent-access`."
  [store user-uid graph-uid access]
  (jdbc/with-transaction [tx (:datasource store)]
                         (let [{:keys [role] :as row} (require-graph! tx graph-uid user-uid)
                               access (or (#{:none :read :write} (keyword access))
                                          (fail! :invalid-agent-access "Agents may do `none`, `read` or `write`."))
                               change {:graph_uid    graph-uid
                                       :user_uid     user-uid
                                       :role         role
                                       :agent_access (name access)}]
                           (if (by-hand? row)
                             (queries/update-graph-member! tx change)
                             (queries/put-agent-access-by-group! tx change))
                           (->graph tx (require-graph! tx graph-uid user-uid)))))


;; Who is in a graph

(defn join!
  "Puts a new account in a graph. In the first graph an admin is an owner, and in any other
  everyone is a member. `account` is as `athens.features.accounts.core` describes it. Needs
  a transaction. Returns nil."
  [tx graph-uid {:user/keys [uid role created-at]}]
  (insert-member! tx graph-uid uid (if (and (= first-graph graph-uid) (= :admin role)) :owner :member) created-at)
  nil)


(defn add-person!
  "Puts the account with this email address in a graph, as a member, and returns the graph.
  Case and spaces at the ends of the address do not count. Someone who is in it through a
  group then stays when they leave the group.

  Only an owner of the graph can. Refuses as `require-owner!` does, and with:

  - `:invalid-email`, as `accounts/normalize-email` does
  - `:no-account` when no active account has the address
  - `:in-graph` for someone whom an owner added already"
  [store user-uid graph-uid email]
  (jdbc/with-transaction [tx (:datasource store)]
                         (require-owner! tx graph-uid user-uid)
                         (let [{:user/keys [uid]} (or (accounts/of-address tx email)
                                                      (fail! :no-account "Nobody here has an account with this email address."))]
                           (when (by-hand? (row-of-member tx graph-uid uid))
                             (fail! :in-graph "This person is in the graph already."))
                           (insert-member! tx graph-uid uid :member (str (Instant/now)))
                           (->graph tx (require-graph! tx graph-uid user-uid)))))


(defn- keep-an-owner!
  "Refuses when this account is the only active owner of the graph."
  [tx graph-uid user-uid]
  (when (= [user-uid] (keep #(when (= :owner (:graph/role %)) (:user/uid %)) (people-of tx graph-uid)))
    (fail! :last-owner "A graph needs an owner. Make someone else an owner first.")))


(defn- require-person!
  [tx graph-uid user-uid]
  (or (row-of-member tx graph-uid user-uid)
      (fail! :not-in-graph "This person is not in the graph.")))


(defn- set-role!
  "Someone who becomes an owner is in the graph by hand from then on, so that a group never
  takes an owner away."
  [tx graph-uid user-uid role]
  (let [{:keys [agent-access] :as row} (require-person! tx graph-uid user-uid)]
    (cond
      (by-hand? row)  (queries/update-graph-member! tx {:graph_uid    graph-uid
                                                        :user_uid     user-uid
                                                        :role         (name role)
                                                        :agent_access agent-access})
      (= :owner role) (insert-member! tx graph-uid user-uid :owner (str (Instant/now))))))


(defn change-role!
  "Makes someone in a graph an `:owner` or a `:member`, as a keyword or as text, and returns
  the graph. An owner can do so for themselves too. An owner stays in the graph whatever
  groups they are in, also after they are made a member again.

  Only an owner of the graph can. Refuses as `require-owner!` does, and with:

  - `:invalid-role`
  - `:not-in-graph` for someone who is not in the graph
  - `:last-owner` when the graph would have no owner"
  [store user-uid graph-uid person-uid role]
  (jdbc/with-transaction [tx (:datasource store)]
                         (require-owner! tx graph-uid user-uid)
                         (let [role (or (#{:owner :member} (keyword role))
                                        (fail! :invalid-role "Role must be owner or member."))]
                           (require-person! tx graph-uid person-uid)
                           (when (= :member role)
                             (keep-an-owner! tx graph-uid person-uid))
                           (set-role! tx graph-uid person-uid role)
                           (->graph tx (require-graph! tx graph-uid user-uid)))))


(defn remove-person!
  "Takes someone out of a graph, and returns who is left, as `people` does. What they wrote
  stays. Everyone can take themselves out, and an owner of the graph anyone.

  Refuses as `require-owner!` does. Refuses with `:not-in-graph` someone who is not in the
  graph, and with `:last-owner` the only owner, also when nobody else is in the graph.
  Refuses with `:in-group` someone whom a group lets in, as they would still be there."
  [store user-uid graph-uid person-uid]
  (jdbc/with-transaction [tx (:datasource store)]
                         (if (= user-uid person-uid)
                           (require-graph! tx graph-uid user-uid)
                           (require-owner! tx graph-uid user-uid))
                         (require-person! tx graph-uid person-uid)
                         (keep-an-owner! tx graph-uid person-uid)
                         (when-some [[group] (get (groups-by-person tx graph-uid) person-uid)]
                           (fail! :in-group (if (= user-uid person-uid)
                                              (str "You are here through the group " group ". Whoever manages that group can take you out of it.")
                                              (str "The group " group " lets this person in. Take them out of the group, or the group out of the graph."))))
                         (queries/delete-graph-member! tx {:graph_uid graph-uid :user_uid person-uid})
                         (mapv #(dissoc % :graph/role) (people-of tx graph-uid))))


;; Groups

(defn add-group!
  "Lets everyone in a group of the provider of single sign-on use a graph, from now on, and
  returns the graph. Spaces at the ends of `group-name` do not count. Changes nothing when
  the group may use it already.

  Only an owner of the graph can, and for a group they are in themselves, unless they are an
  admin. Refuses as `require-owner!` does, and with:

  - `:invalid-group-name` for nil, a blank name, and one of more than 200 characters
  - `:not-in-group` for a group that someone who is no admin is not in"
  [store user-uid graph-uid group-name]
  (jdbc/with-transaction [tx (:datasource store)]
                         (require-owner! tx graph-uid user-uid)
                         (let [group-name (some-> group-name str/trim)]
                           (when-not (<= 1 (count group-name) 200)
                             (fail! :invalid-group-name "A group needs a name of 1 to 200 characters."))
                           (when-not (or (some #{group-name} (provider-groups/of tx user-uid))
                                         (= :admin (:user/role (accounts/active tx user-uid))))
                             (fail! :not-in-group "You can only add a group that you are in yourself."))
                           (queries/insert-graph-group! tx {:group_uid  (str (random-uuid))
                                                            :graph_uid  graph-uid
                                                            :group_name group-name
                                                            :now        (str (Instant/now))})
                           (->graph tx (require-graph! tx graph-uid user-uid)))))


(defn groups-to-choose
  "Returns the names of all groups that an admin can let into a graph without knowing how
  they are spelled, as `athens.features.provider-groups.core/of-directory` does.

  Refuses as `accounts/require-admin!` does."
  [store user-uid]
  (jdbc/with-transaction [tx (:datasource store)]
                         (accounts/require-admin! tx user-uid)
                         (provider-groups/of-directory tx)))


(defn remove-group!
  "Ends that a group may use a graph, and returns the graph. Who is in the graph only through
  this group is out at once. `group-uid` is the `:group/uid` of the group in this graph.

  Only an owner of the graph can. Refuses as `require-owner!` does, and with
  `:group-not-in-graph` when the graph has no such group."
  [store user-uid graph-uid group-uid]
  (jdbc/with-transaction [tx (:datasource store)]
                         (require-owner! tx graph-uid user-uid)
                         (when-not (sqlite/changed? (queries/delete-graph-group! tx {:graph_uid graph-uid :group_uid group-uid}))
                           (fail! :group-not-in-graph "This group is not in the graph."))
                         (->graph tx (require-graph! tx graph-uid user-uid))))


(defn of-group
  "Returns the graphs that a group may use, as maps with `:graph/uid` and `:graph/people`,
  everyone who is in the graph now, as in a graph. Takes the store or an open transaction."
  [store-or-tx group-name]
  (let [db (sqlite/connectable store-or-tx)]
    (mapv (fn [{:keys [graph-uid]}]
            {:graph/uid graph-uid :graph/people (people-of db graph-uid)})
          (queries/graphs-of-group db {:group_name group-name}))))


(defn rename-group!
  "Says that a group has another name now, so that it goes on using the same graphs. Needs a
  transaction. Returns nil."
  [tx old-name new-name]
  (queries/rename-graph-group! tx {:old_name old-name :new_name new-name})
  nil)


;; Deleting

(defn delete!
  "Deletes a graph: no person and no group is in it from now on, and its name is not kept.
  Needs a transaction, in which the caller also ends what else refers to the graph. Returns nil.
  What the graph keeps outside this store is still there: see `to-erase`.

  Only an owner of the graph can. Refuses as `require-owner!` does, and with `:first-graph`
  an owner of the first graph, which every installation has."
  [tx graph-uid user-uid]
  (require-owner! tx graph-uid user-uid)
  (when (= first-graph graph-uid)
    (fail! :first-graph "The first graph of a server cannot be deleted."))
  (queries/mark-graph-deleted! tx {:graph_uid graph-uid :now (str (Instant/now))})
  (queries/delete-graph-members! tx {:graph_uid graph-uid})
  (queries/delete-graph-groups! tx {:graph_uid graph-uid})
  (queries/delete-agent-access-by-group! tx {:graph_uid graph-uid})
  nil)


(defn to-erase
  "Returns the deleted graphs whose content is not yet known to be gone, the first deleted
  first. Each is a map with `:graph/uid` and `:graph/ledger`."
  [store]
  (mapv (fn [{:keys [graph-uid ledger]}]
          {:graph/uid graph-uid :graph/ledger ledger})
        (queries/graphs-to-erase (:datasource store) {})))


(defn erased!
  "Notes that the content of a deleted graph is gone, so that `to-erase` leaves it out.
  Changes nothing for any other graph. Returns nil."
  [store graph-uid]
  (queries/mark-graph-erased! (:datasource store) {:graph_uid graph-uid :now (str (Instant/now))})
  nil)


;; For an admin of the server

(defn- ->summary
  [db {:keys [graph-uid] :as row}]
  {:graph/uid        graph-uid
   :graph/name       (:name row)
   :graph/color      (keyword (:color row))
   :graph/created-at (:created-at row)
   :graph/ledger     (:ledger row)
   :graph/owners     (into [] (comp (filter #(= :owner (:graph/role %)))
                                    (map #(dissoc % :graph/role)))
                           (people-of db graph-uid))})


(defn all
  "Returns every graph of this installation, the oldest first, for an admin, who need not be
  in them. It says no more than who the owners are: `:graph/uid`, `:graph/name`,
  `:graph/color`, `:graph/created-at`, `:graph/owners`, which are as `people` returns them,
  and `:graph/ledger`, nil for the first graph.

  Refuses as `accounts/require-admin!` does."
  [store user-uid]
  (jdbc/with-transaction [tx (:datasource store)]
                         (accounts/require-admin! tx user-uid)
                         (mapv #(->summary tx %) (queries/all-graphs tx {}))))


(defn name-owner!
  "Makes someone who is in a graph an owner of it, for an admin, when it has no owner any
  more. Returns the graph as `all` does. It lets nobody into the graph.

  Refuses as `accounts/require-admin!` does, and with:

  - `:not-found` when there is no such graph
  - `:has-owner` when the graph has an owner
  - `:not-in-graph` for someone who is not in the graph"
  [store user-uid graph-uid person-uid]
  (jdbc/with-transaction [tx (:datasource store)]
                         (accounts/require-admin! tx user-uid)
                         (let [summary #(some (fn [row] (when (= graph-uid (:graph-uid row)) (->summary tx row)))
                                              (queries/all-graphs tx {}))
                               graph   (or (summary) (fail! :not-found "There is no such graph."))]
                           (when (seq (:graph/owners graph))
                             (fail! :has-owner "This graph has an owner."))
                           (set-role! tx graph-uid person-uid :owner)
                           (summary))))
