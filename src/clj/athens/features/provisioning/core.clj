(ns athens.features.provisioning.core
  "A directory, such as Okta or Microsoft Entra, that says with SCIM who has an account and
  what groups there are.

  The directory sees everyone with an account, also those who were here before it. What it
  says about someone counts from then on: their name, their email address, and whether their
  account is active. It never sees a password, and never signs anybody in.

  Its groups give people what `athens.features.provider-groups.core` says, while they count."
  (:require
    [athens.features.provisioning.impl.groups :as groups]
    [athens.features.provisioning.impl.people :as people]
    [athens.lib.scim.core                     :as scim]))


(defn handler
  "Returns the Ring handler of what a directory asks, see `athens.lib.scim.core/handler`.
  `token` is what the directory has to send.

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
