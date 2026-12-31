(ns athens.features.provisioning.core
  "A directory that says who has an account and what groups there are. It calls Athens with
  SCIM, as Okta and Microsoft Entra do, see `handler`. Or Athens reads it, see `follow!`.
  An installation has one directory.

  What it says about someone counts from then on: their name, their email address, and
  whether their account is active. It never sees a password, and never signs anybody in.

  Its groups give people what `athens.features.provider-groups.core` says, while they count."
  (:require
    [athens.features.accounts.core            :as accounts]
    [athens.features.provisioning.impl.groups :as groups]
    [athens.features.provisioning.impl.people :as people]
    [athens.features.provisioning.impl.photos :as photos]
    [athens.lib.scim.core                     :as scim]))


(defn- as-person
  [{:keys [id] :as person}]
  (-> person (dissoc :id) (assoc :external-id id)))


(defn handler
  "Returns the Ring handler of what a directory asks, see `athens.lib.scim.core/handler`.
  `token` is what the directory has to send. It sees everyone with an account, also those who
  were here before it.

  - A new person gets an account, as a member, that waits for their first sign-in: see
    `of-identity!`. Someone whose address has an account already keeps that one, and only
    when the directory did not say anything of it yet. The first account of an installation
    is never made here.
  - A person who is not active has their account taken away: their tokens are gone and their
    sessions do not work. When they are active again, they have the account back.
  - A person who is deleted loses their account for good. Someone new can have their address.
    What they wrote stays.
  - The last administrator that was made here can not be taken away.
  - A group that gets another name goes on opening the same graphs. A group that is deleted
    opens none, and a new one with that name opens them again.

  `tell` has these keys:

  - `:first-graph?`, whether a new person is in the first graph
  - `:welcome!`, a function of the store and the uid of an account that is there from now on
  - `:signed-out!`, a function of the uid of an account that is not there any more
  - `:moved!`, a function of the uid of a graph, and the people who were and are in it, as
    `graph-access/of-group` gives them. It is called for each graph that a changed group opens.
  - `:rename!`, a function of an account, its new name, and a function without arguments that
    saves that name. When it throws, the account keeps the old name for now."
  [store token tell]
  (scim/handler token
                {:all      #(people/all store)
                 :one      #(people/one store %)
                 :add!     #(people/add! store tell %)
                 :replace! #(people/replace! store tell %)
                 :remove!  #(people/remove! store tell %)}
                {:all      #(groups/all store)
                 :one      #(groups/one store %)
                 :add!     #(groups/add! store tell %)
                 :replace! #(groups/replace! store tell %)
                 :remove!  #(groups/remove! store tell %)}))


(defn follow!
  "Makes the accounts and groups those that a directory has now. `directory` is everything in
  it, as `athens.lib.ldap.core/reader` reads it. `tell` is as in `handler`, and so is what
  happens to people and groups, but for this:

  - Someone who is not in the directory any more has their account taken away. When they are
    in it again, also with another id and the same address, they have the account back.
  - An account that the directory never had stays as it is.
  - Someone whom an administrator took away here stays away, until they have left the
    directory and come back.
  - A group is new when neither its id nor its name was there before.
  - A person has the photo that the directory has, made small, and none when it has none.
    `tell` has `:new-photos!` too, a function of the store and the uids of the accounts whose
    photo is another one or gone.

  Changes nothing when there is nobody in `directory`, which is more likely a mistake than a
  company without people, and before there is a first account.

  What is refused stops nothing else. Returns the refusals, each a map with `:external-id`,
  the id in the directory, or nil when it is about everything, and `:why`, a sentence without
  anybody's name. Calling it again with the same directory changes nothing, and returns the
  same refusals."
  [store tell {:keys [people] :as directory}]
  (cond
    (empty? people)
    [{:external-id nil :why "There is nobody in the directory, so nothing was changed."}]

    (not (accounts/any? store))
    [{:external-id nil :why "Athens has no account yet. Make the first one with the setup token."}]

    :else
    (let [refused (people/follow! store tell (map as-person people))
          uid-of  (people/uids store)]
      (into (into refused (photos/follow! store tell uid-of people))
            (groups/follow! store tell
                            (for [{:keys [id member-ids] group-name :name} (:groups directory)]
                              {:external-id id
                               :name        group-name
                               :member-ids  (keep uid-of member-ids)}))))))


(defn of-identity!
  "Returns the account of someone who signs in for the first time, when the directory made or
  named it, and connects it to their identity: from then on they sign in to it with that.
  Returns nil when there is none, or it is not active.

  `identity` has `:issuer`, `:subject`, `:external-id`, `:email` and `:email-verified?`. The
  person is the one with that id in the directory, or else the one with that address, if it
  is verified.

  Refuses with `:conflict` when the account is connected to another identity."
  [store identity]
  (people/of-identity! store identity))


(defn name-of
  "Returns the name that the directory has for the person with this account. Returns nil when
  it never said anything about them."
  [store user-uid]
  (people/name-of store user-uid))
