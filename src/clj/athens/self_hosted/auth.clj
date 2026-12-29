(ns athens.self-hosted.auth
  "Whether someone may act in a graph, for what comes over a connection."
  (:require
    [athens.features.graph-access.core :as graph-access]
    [athens.features.sign-in.core      :as sign-in]))


(defn active-member
  "The account of a session, when it is in this graph. Asked live, like
  `sign-in/signed-in`: someone who is taken out of a graph can do nothing more in it,
  also over a connection that is open."
  [store graph session]
  (when-some [{:user/keys [uid] :as user} (sign-in/signed-in store session)]
    (when (graph-access/in? store graph uid)
      user)))
