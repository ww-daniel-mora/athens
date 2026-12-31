(ns athens.self-hosted.directory
  "Tells the open clients who is in their graph."
  (:require
    [athens.common-events                 :as common-events]
    [athens.features.accounts.core        :as accounts]
    [athens.features.graph-access.core    :as graph-access]
    [athens.features.provider-groups.core :as provider-groups]
    [athens.self-hosted.clients           :as clients]
    [clojure.set                          :as set]))


(defn show!
  "Sends the people of a graph, as `graph-access/people` returns them, to everyone who has
  the graph open. A client asks for them itself only when it starts."
  [graph people]
  (clients/broadcast! graph (common-events/build-users-directory-updated-event people)))


(defn welcome!
  "Shows someone with a new account to the others in their graph, who could not mention them
  until they load the page again otherwise."
  [store new-user-uid]
  (doseq [{:graph/keys [uid]} (graph-access/mine store new-user-uid)]
    (show! uid (graph-access/people store uid new-user-uid))))


(defn show-photos!
  "Shows the new photos of these accounts to everyone who has a graph open that one of them is
  in, once for each graph. Someone whose account was taken away is in none."
  [store user-uids]
  (let [graph-of (into {}
                       (for [uid              user-uids
                             :when            (accounts/active store uid)
                             {graph :graph/uid} (graph-access/mine store uid)]
                         [graph uid]))]
    (doseq [[graph uid] graph-of]
      (show! graph (graph-access/people store graph uid)))))


(defn moved!
  "Tells everyone in a graph who is in it now, when that is not who was in it before. Whoever
  is no longer in it has the graph closed at once, as an open connection would go on
  receiving every edit. Both are the people of `graph-access/people`."
  [graph before now]
  (when (not= (set (map :user/uid before)) (set (map :user/uid now)))
    (run! #(clients/disconnect-user! % graph)
          (set/difference (set (map :user/uid before)) (set (map :user/uid now))))
    (show! graph (mapv #(select-keys % [:user/uid :user/display-name :user/photo]) now))))


(defn remember-groups!
  "Remembers the groups of an account, as `provider-groups/remember!` does, and tells the
  graphs that this lets them into or takes them out of."
  [store user-uid groups]
  (let [graphs #(into {} (map (juxt :graph/uid :graph/people)) (graph-access/mine store user-uid))
        me?    (comp #{user-uid} :user/uid)
        before (graphs)
        _      (provider-groups/remember! store user-uid groups)
        now    (graphs)]
    (doseq [[graph people] before
            :when (not (contains? now graph))]
      (moved! graph people (remove me? people)))
    (doseq [[graph people] now
            :when (not (contains? before graph))]
      (moved! graph (remove me? people) people))))
