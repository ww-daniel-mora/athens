(ns athens.common-events
  "Event as Verbs executed on Knowledge Graph"
  (:require
    [athens.common.utils :as utils]
    [cognitect.transit :as transit]
    #?(:cljs [com.cognitect.transit.types :as ty]))
  #?(:clj
     (:import
       (java.io
         ByteArrayInputStream
         ByteArrayOutputStream))))


;; Limits

;; There doesn't seem to be a max for nginx
;; https://serverfault.com/questions/1034906/can-nginx-limit-incoming-websocket-message-size
;; Was able to transmit 500mb over websocket from the server to client.
;; Let's settle on a nice sensible 1MB limit for now.
(def max-event-size-in-bytes (* 1 1000 1000))


(defn valid-serialized-event?
  [serialized-event]
  (< (count serialized-event) max-event-size-in-bytes))


(defn validate-serialized-event
  [serialized-event]
  (when-not (valid-serialized-event? serialized-event)
    (ex-info "Serialized event is larger than 1 MB" {})))


(defn ignore-serialized-event-validation?
  [event]
  ;; These are as large as what they tell of: the whole graph, or all the blocks that a
  ;; new name of a page is in.
  (-> event :event/type #{:graph/loaded :graph/part :graph/changed}))


;; serialization and limits

#?(:cljs
   ;; see https://github.com/cognitect/transit-cljs/issues/41#issuecomment-503287258
   (extend-type ty/UUID IUUID))


(def serialization-type :json)


(defn serialize
  [event]
  #?(:cljs (-> (transit/writer serialization-type)
               (transit/write event))
     :clj  (let [out    (ByteArrayOutputStream. 4096)
                 writer (transit/writer out serialization-type)]
             (transit/write writer event)
             (.toString out))))


(defn deserialize
  [serialized-event]
  #?(:cljs (-> (transit/reader serialization-type)
               (transit/read serialized-event))
     :clj  (let [in     (ByteArrayInputStream. (.getBytes serialized-event))
                 reader (transit/reader in serialization-type)]
             (transit/read reader))))


;; building events

;; - confirmation events

(defn build-event-accepted
  "Builds ACK Event Response accepting this event. seq is its place in the op
  log, for events that are logged."
  ([id]
   {:event/id     id
    :event/status :accepted})
  ([id seq]
   (assoc (build-event-accepted id) :event/seq seq)))


(defn build-event-rejected
  "Builds Rejection Event Response with `:reject/reason & :reject/data`."
  [id message data]
  {:event/id      id
   :event/status  :rejected
   :reject/reason message
   :reject/data   data})


;; - graph events

(defn build-graph-loaded-event
  "The whole graph as `records`, as of entry `seq` of the op log `log-id`."
  [records log-id seq]
  {:event/id   (utils/gen-event-id)
   :event/type :graph/loaded
   :event/args {:records records
                :log-id  log-id
                :seq     seq}})


(defn build-graph-changed-event
  "What the event `id`, entry `seq` of the op log, made of the graph: the records to
  `:put`, and the uids to `:remove`."
  [id seq {:keys [put remove]}]
  {:event/id   id
   :event/type :graph/changed
   :event/args {:seq seq :put put :remove remove}})


(defn build-graph-read-event
  "Asks for up to `limit` of the blocks that answer `question`, from the start or `after`
  what the last answer had as `:next`. See `schema/question`."
  [question limit after]
  {:event/id   (utils/gen-event-id)
   :event/type :graph/read
   :event/args (cond-> {:question question :limit limit}
                 after (assoc :after after))})


(defn build-graph-part-event
  "The answer to the `:graph/read` event `id`, as of entry `seq` of the op log."
  [id seq records next]
  {:event/id   id
   :event/type :graph/part
   :event/args (cond-> {:seq seq :records records}
                 next (assoc :next next))})


;; - presence events

(def protocol
  "Goes up when a client from before the change cannot follow the graph any more. A tab
  can stay open while the server gets a new version. 2: the graph comes as records."
  2)


(defn build-presence-hello-event
  "Builds `:presence/hello` event with `session-intro`. No password - the
  handshake used to optionally carry one, but the backend's actual auth
  decision has always been the HTTP session cookie
  (athens.features.sign-in.core/signed-in), never this field.

  `position` is the {:log-id :seq} up to which the client has the graph, or nil.
  The server then sends what came after, or the whole graph if it cannot. With
  `pages-only?` that is the pages without their blocks, see `build-graph-read-event`."
  [session-intro position & {:keys [pages-only?]}]
  (let [event-id (utils/gen-event-id)]
    {:event/id   event-id
     :event/type :presence/hello
     :event/args (cond-> {:session-intro session-intro
                          :protocol      protocol}
                   position    (assoc :position position)
                   pages-only? (assoc :pages-only? true))}))


(defn build-presence-session-id-event
  "Builds `:presence/session-id` event with `session-id` for the client."
  [session-id]
  (let [event-id (utils/gen-event-id)]
    {:event/id   event-id
     :event/type :presence/session-id
     :event/args {:session-id session-id}}))


(defn build-presence-online-event
  "Builds `:presence/online` event with `session` that went online."
  [session]
  (let [event-id (utils/gen-event-id)]
    {:event/id   event-id
     :event/type :presence/online
     :event/args session}))


(defn build-presence-all-online-event
  "Builds `:presence/all-online` event with all active users."
  [sessions]
  (let [event-id (utils/gen-event-id)]
    {:event/id   event-id
     :event/type :presence/all-online
     :event/args (vec sessions)}))


(defn build-presence-offline-event
  [session]
  (let [event (build-presence-online-event session)]
    (assoc event :event/type :presence/offline)))


(defn build-presence-update-event
  "Builds `:presence/update` event with `session-id` and map of session props to update."
  [session-id updates]
  (let [event-id (utils/gen-event-id)]
    {:event/id   event-id
     :event/type :presence/update
     :event/args (merge {:session-id session-id}
                        updates)}))


;; - users events

(defn build-users-directory-updated-event
  "Builds `:users/directory-updated` event with the full, current
  `users` directory (uid, display-name and photo id only, the same non-sensitive shape
  GET /api/v1/users already returns) - broadcast whenever a new account
  is created, so every already-connected session's local directory (used
  for @mention/task-assignee autocomplete) picks up the new account live
  instead of only at that session's own next login."
  [users]
  (let [event-id (utils/gen-event-id)]
    {:event/id   event-id
     :event/type :users/directory-updated
     :event/args {:users (vec users)}}))


(defn build-atomic-event
  "Builds atomic graph operation"
  [atomic-op]
  (let [event-id (utils/gen-event-id)]
    {:event/id   event-id
     :event/type :op/atomic
     :event/op   atomic-op
     :event/create-time (utils/now-ts)}))


(defn add-presence
  [event presence-id]
  (merge event {:event/presence-id presence-id}))


(defn add-user-uid
  "Writes on an event which account made it: `resolver.atomic/resolve-event-tx` keeps
  that as `:event/user`. The server must pass the account that it knows for the
  connection, never what a client sent, because it checks by this who may change what."
  [event user-uid]
  (merge event {:event/user-uid user-uid}))


(defn find-event-or-atomic-op-type
  "Finds `:event/type` or type of atomic op"
  [event-or-op]
  (let [event? (and (contains? event-or-op :event/type)
                    (not= :op/atomic (:event/type event-or-op)))]
    (if event?
      (:event/type event-or-op)
      (let [op      (or (:event/op event-or-op)
                        event-or-op)
            atomic? (:op/atomic? op)]
        (if atomic?
          (:op/type op)
          (let [trigger (:op/trigger op)]
            (or (:op/type trigger)
                trigger)))))))
