(ns athens.self-hosted.web.graph-read
  "Answers clients that ask for a part of the graph over the live connection."
  (:require
    [athens.common-events              :as common-events]
    [athens.self-hosted.auth           :as auth]
    [athens.self-hosted.clients        :as clients]
    [athens.self-hosted.op-log         :as op-log]
    [athens.self-hosted.parts          :as parts]
    [athens.self-hosted.web.datascript :as web.datascript]))


(defn handler
  "Sends the part that the event asks for, and returns the answer that follows it."
  [{:keys [conn]} {log :connection} secure-store channel http-session {:event/keys [id args]}]
  (if (nil? (auth/active-session-user secure-store http-session))
    (common-events/build-event-rejected id "Not authenticated" {:auth-error :not-authenticated})
    (let [{:keys [question after limit]} args
          db                             @conn]
      (if-some [{:keys [uids next]} (parts/uids db question after limit)]
        (let [records (parts/records db uids)]
          ;; They are sent under the lock: a change is either in them or sent after them.
          ;; Nobody can write in that time, so all that takes long is done before. Only when
          ;; someone wrote meanwhile are the records made again.
          (locking web.datascript/single-writer-guard
            (let [records (if (identical? db @conn) records (parts/records @conn uids))]
              (clients/send! channel (common-events/build-graph-part-event id (op-log/position log) records next))))
          (common-events/build-event-accepted id))
        (common-events/build-event-rejected id "This is no place in the answer" {:validation-error :no-such-place})))))
