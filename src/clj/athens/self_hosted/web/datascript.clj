(ns athens.self-hosted.web.datascript
  (:require
    [athens.common-db                      :as common-db]
    [athens.common-events                  :as common-events]
    [athens.common-events.resolver.atomic  :as atomic-resolver]
    [athens.common-events.schema           :as schema]
    [athens.common.logging                 :as log]
    [athens.self-hosted.clients            :as clients]
    [athens.self-hosted.components.metrics :as metrics]
    [athens.self-hosted.event-log          :as event-log]
    [athens.self-hosted.web.persistence    :as persistence]
    [datascript.core                       :as d])
  (:import
    (clojure.lang
      ExceptionInfo)))


(def supported-atomic-ops
  #{:block/new
    :block/save
    :block/open
    :block/remove
    :block/move
    :page/new
    :page/rename
    :page/merge
    :page/remove
    :shortcut/new
    :shortcut/remove
    :shortcut/move
    :composite/consequence})


;; We use a lock to ensure the order of event log writes and database transacts matches
;; and occurs in order.
(def single-writer-guard (Object.))


(defn exec!
  [{:keys [conn]} fluree config {:event/keys [id] :as event}]
  (locking single-writer-guard
    (let [start-ns (System/nanoTime)]
      (try
        (when-not (-> config :config :in-memory?)
          (event-log/add-event! fluree id event))
        (atomic-resolver/resolve-transact! conn event)
        (when-some [persist-base-path (-> config :config :datascript :persist-base-path)]
          (when (persistence/throttled-save! persist-base-path conn event)
            (log/info "Persisted DataScript db as of event id" id)))
        (metrics/inc! :athens/event-processed-total {:status "accepted"})
        (metrics/gauge-set! :athens/datascript-conn-datoms (count (:eavt @conn)))
        (common-events/build-event-accepted id)
        (catch ExceptionInfo ex
          (let [err-msg   (ex-message ex)
                err-data  (ex-data ex)
                err-cause (ex-cause ex)]
            (log/error ex (str "Exec event-id: " id
                               " FAIL: " (pr-str {:msg   err-msg
                                                  :data  err-data
                                                  :cause err-cause})))
            (metrics/inc! :athens/event-processed-total {:status "rejected"})
            (common-events/build-event-rejected id err-msg err-data)))
        (finally
          (metrics/observe! :athens/event-processing-duration-seconds
                            (/ (- (System/nanoTime) start-ns) 1e9)))))))


(defn- comment-block?
  [db block-eid]
  (= "[[athens/comment]]" (common-db/get-entity-type db block-eid)))


(defn- comment-author-uid
  [db block-eid]
  (-> (d/entity db block-eid)
      :block/create
      :event/user
      :user/uid))


(defn authorized?
  "A narrow, additive check, not a general per-block ACL system (see
  docs/AUTH_DESIGN.md's explicit non-goal on that): only rejects a
  :block/save or :block/remove op that targets an *existing comment*
  block whose recorded author (:block/create's :event/user, see
  common_db.cljc's v5-schema) resolves to a different account than the
  sender. Ops on anything else - ordinary content, a comment with no
  recorded author (pre-migration/legacy content, see
  MODERNIZATION_LEARNINGS.md's identity-migration entry), a target that
  doesn't exist - are always allowed. This is the one self-referential
  authorization case asked for: only a comment's own author can edit or
  remove it."
  [db {:op/keys [type args]} sender-uid]
  (let [target-uid (:block/uid args)]
    (or (not (#{:block/save :block/remove} type))
        (not target-uid)
        (let [eid [:block/uid target-uid]]
          (or (not (d/entity db eid))
              (not (comment-block? db eid))
              (let [author-uid (comment-author-uid db eid)]
                (or (nil? author-uid) (= author-uid sender-uid))))))))


(defn atomic-op-handler
  "Stamps the connection's own server-resolved :user/uid onto the event
  before exec! - never the client's, and never anything client-supplied.
  Every registered client session has one (accounts are mandatory as of
  presence.clj's hello-handler; see docs/AUTH_DESIGN.md), so this is
  always present, not a best-effort annotation."
  [datascript fluree config channel {:event/keys [id op] :as event}]
  (let [{:keys [username user/uid]} (clients/get-client-session channel)
        {:op/keys [type]}           op
        event                       (common-events/add-user-uid event uid)]
    (log/debug "username:" username
               "event-id:" id
               "-> Received Atomic Op Type:" (pr-str type))
    (cond
      (not (contains? supported-atomic-ops type))
      (common-events/build-event-rejected id
                                          (str "Under development event: " type)
                                          {:unsuported-type type})

      (not (authorized? @(:conn datascript) op uid))
      (common-events/build-event-rejected id
                                          "Not authorized to modify this comment"
                                          {:auth-error :not-comment-author})

      :else
      (exec! datascript fluree config event))))


(defn process-event!
  "Validates, execs, and (on success) broadcasts a server-constructed
  event to all connected clients - the shared path for every non-WS
  event source (REST /api/path/write, admin routes, auth/invite
  completion, OIDC login). Moved here from web.api so that namespace can
  depend on web.auth (for real-account authentication) without a cycle -
  web.auth itself needs this function for invite-completion/login."
  [datascript fluree config evt]
  (when-not (schema/valid-event? evt)
    (throw (ex-info "Invalid event" {:event   evt
                                     :explain (schema/explain-event evt)})))
  (when (->> evt
             (exec! datascript fluree config)
             :event/status
             (= :accepted))
    (clients/broadcast! evt)
    evt))
