(ns athens.self-hosted.directory
  "Tells the open clients who is in their graph."
  (:require
    [athens.common-events              :as common-events]
    [athens.features.graph-access.core :as graph-access]
    [athens.self-hosted.clients        :as clients]))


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
