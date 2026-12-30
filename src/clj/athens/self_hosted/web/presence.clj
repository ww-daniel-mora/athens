(ns athens.self-hosted.web.presence
  (:require
    [athens.common-events       :as common-events]
    [athens.features.records.core :as records]
    [athens.lib.logging.core    :as log]
    [athens.self-hosted.auth     :as auth]
    [athens.self-hosted.changes  :as changes]
    [athens.self-hosted.clients  :as clients]
    [athens.self-hosted.op-log   :as op-log]))


(def supported-event-types
  #{:presence/hello
    :presence/update})


;; Only genuinely mutable, non-identity presence fields - a live cursor
;; position and a cosmetic color. Anything account/identity-shaped
;; (:user/uid, :user/role, :username - locked to the account's real
;; display-name at hello time, see valid-session) must never be
;; client-settable here: this used to be a blind (merge session args)
;; with no whitelist, which meant a client could rewrite its own
;; server-side session's :user/uid to any value it wanted, and every
;; subsequent :op/atomic event would be durably stamped with the forged
;; identity (web.datascript/atomic-op-handler no longer trusts this
;; cached session for identity at all, as defense in depth on top of
;; this whitelist - but leaving the cache mergeable from arbitrary keys
;; was still worth closing outright, since it's used for other,
;; legitimate purposes like broadcast/display).
(def ^:private mutable-presence-fields
  #{:block-uid :color})


(defn- public-session
  "What other people are told about a connection."
  [session]
  (select-keys session [:session-id :username :color :block-uid]))


(defn- join!
  "Brings the client up to date, from `:position` if it has one, and adds it to those who
  are sent every change. The graph is made and sent without the lock, as it can take
  seconds, and after it what changed meanwhile. Returns whether the client was added.

  `still-active?` says whether the account can still be here. Whoever takes an account
  away then closes its connections that were added, so it is asked after that, and before
  anything new is sent."
  [conn log channel session {:keys [position pages-only?] :as args} still-active?]
  (let [snapshot (op-log/alone log (fn []
                                     (if-some [missed (when position (changes/since log position))]
                                       (do
                                         (clients/add-client! channel session)
                                         (if (still-active?)
                                           (do
                                             (log/debug "Sending" (count missed) "missed changes to authenticated client")
                                             (run! #(clients/send! channel %) missed)
                                             :added)
                                           (do
                                             (clients/remove-client! channel)
                                             nil)))
                                       {:db @conn :seq (op-log/position log)})))]
    (if-some [{:keys [db seq]} (when (map? snapshot) snapshot)]
      (let [records (if pages-only? (records/pages db) (records/all db))
            log-id  (op-log/id log)]
        (when (still-active?)
          (log/debug "Sending" (count records) "records to authenticated client")
          (clients/send! channel (common-events/build-graph-loaded-event records log-id seq))
          (recur conn log channel session (assoc args :position {:log-id log-id :seq seq}) still-active?)))
      (some? snapshot))))


(defn unauthenticated
  "Returns the answer to the message `id` of someone who may not be in this graph, or who is
  not signed in."
  [id]
  (log/warn "Rejected hello with no resolvable account")
  (common-events/build-event-rejected id
                                      "You shall not pass"
                                      {:auth-error :not-authenticated}))


(defn- other-version
  [id]
  (log/warn "Rejected hello of a client from another version")
  (common-events/build-event-rejected id
                                      "Athens has a new version. Reload the page."
                                      {:protocol-error :other-version}))


(defn- valid-session
  [conn log channel id {:keys [session-intro] :as args} session-user still-active?]
  (let [username   (:user/display-name session-user)
        session-id (str (random-uuid))
        session    (assoc (select-keys session-intro mutable-presence-fields)
                          :username   username
                          :session-id session-id
                          :graph      (:graph log)
                          :still-active? still-active?
                          :user/uid   (:user/uid session-user))]
    ;; Presence sessions carry durable account UIDs. Keep them out of logs;
    ;; operational visibility is the connection counter, not identity data.
    (log/info "Authenticated client joined")
    (clients/send! channel (common-events/build-presence-session-id-event session-id))
    (if (join! conn log channel session args still-active?)
      (do
        (clients/send! channel
                       (common-events/build-presence-all-online-event (map public-session (clients/get-client-sessions (:graph log)))))
        (clients/broadcast! (:graph log) (common-events/build-presence-online-event (public-session session)))

        ;; confirm
        (common-events/build-event-accepted id))
      (do
        ;; Someone who joined at the same moment can have been told that it is here.
        (clients/broadcast! (:graph log) (common-events/build-presence-offline-event (public-session session)))
        (unauthenticated id)))))


(defn hello-handler
  "Accounts are mandatory - a connecting client must already have proved
  its identity via /auth/login or the OIDC flow (see
  athens.self-hosted.auth/active-member), and be in this graph, before its
  :presence/hello is accepted. There is no shared-password or anonymous fallback. A
  client that would not understand what it is sent is rejected too."
  [conn log secure-store channel http-session {:event/keys [id args]}]
  (let [account #(auth/active-member secure-store (:graph log) http-session)]
    (if-let [session-user (account)]
      (if (= common-events/protocol (:protocol args))
        (valid-session conn log channel id args session-user account)
        (other-version id))
      (unauthenticated id))))


(defn update-handler
  [channel {:event/keys [id args]}]
  ;; Only a channel that :presence/hello registered has a session. Updating
  ;; the registry for any other channel would create its entry, and every
  ;; entry receives every broadcast: an unauthenticated socket would then be
  ;; sent all live edits.
  (if-let [{:keys [session-id graph]} (clients/get-client-session channel)]
    (let [args                  (select-keys args mutable-presence-fields)
          ;; Always build a new event with the session-id for this channel.
          ;; If the client sends a incorrect/spoofed session-id, it will be ignored.
          presence-update-event (common-events/build-presence-update-event session-id args)]
      (swap! clients/clients (fn [registry]
                               (if (contains? registry channel)
                                 (update registry channel merge args)
                                 registry)))
      (clients/broadcast! graph presence-update-event)
      (common-events/build-event-accepted id))
    (common-events/build-event-rejected id
                                        :introduce-yourself
                                        {:protocol-error :client-not-introduced})))


(defn goodbye-handler
  [session]
  (let [presence-offline-event (athens.common-events/build-presence-offline-event (public-session session))]
    (clients/broadcast! (:graph session) presence-offline-event)))


(defn presence-handler
  [conn log secure-store channel http-session {:event/keys [type] :as event}]
  (condp = type
    :presence/hello  (hello-handler conn log secure-store channel http-session event)
    ;; presence/goodbye is called on client close.
    :presence/update (update-handler channel event)))
