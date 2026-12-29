(ns athens.self-hosted.directory
  "Tells the open clients who is in their graph."
  (:require
    [athens.common-events            :as common-events]
    [athens.self-hosted.clients      :as clients]
    [athens.self-hosted.secure-store :as secure-store]))


(defn welcome!
  "Sends the people of the first graph to everyone who has it open, as someone with a new
  account is in it now. A client asks for them itself only when it starts, so without this
  nobody could mention the new one until then."
  [store new-user-uid]
  (clients/broadcast! secure-store/first-graph
                      (common-events/build-users-directory-updated-event
                        (secure-store/list-directory store secure-store/first-graph new-user-uid))))
