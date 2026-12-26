(ns athens.self-hosted.web.presence
  (:require
    [athens.common-events       :as common-events]
    [athens.common.logging      :as log]
    [athens.self-hosted.auth     :as auth]
    [athens.self-hosted.clients  :as clients]
    [athens.self-hosted.op-log   :as op-log]
    [athens.self-hosted.web.datascript :as web.datascript]
    [datascript.core             :as d]))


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


(def ^:private max-missed-events
  "Past this, the whole graph is quicker for a client than what it missed."
  1000)


(defn- missed-events
  "What the graph got after position, or nil if the client has to start over: it
  knows another log, or has too much to catch up on."
  [log {:keys [log-id seq]}]
  (let [here (op-log/position log)]
    (cond
      (not (and (= log-id (op-log/id log))
                (<= 0 (- here seq) max-missed-events)))
      nil

      (= seq here)
      []

      :else
      (into []
            (comp (take-while #(<= (:seq %) here))
                  (map (fn [{:keys [seq event]}] (assoc event :event/seq seq))))
            (op-log/entries log seq)))))


(defn- send-graph!
  "Brings the client up to date, from position if it has one."
  [conn log channel position]
  (if-some [events (when position (missed-events log position))]
    (do
      (log/debug "Sending" (count events) "missed events to authenticated client")
      (run! #(clients/send! channel %) events))
    (let [datoms (mapv (comp vec seq) (d/datoms @conn :eavt))]
      (log/debug "Sending" (count datoms) "eavt datoms to authenticated client")
      (clients/send! channel (common-events/build-db-dump-event datoms (op-log/id log) (op-log/position log))))))


(defn- valid-session
  [conn log channel id {:keys [session-intro position]} session-user]
  (let [username   (:user/display-name session-user)
        session-id (str (random-uuid))
        session    (assoc (select-keys session-intro mutable-presence-fields)
                          :username   username
                          :session-id session-id
                          :user/uid   (:user/uid session-user))]
    ;; Presence sessions carry durable account UIDs. Keep them out of logs;
    ;; operational visibility is the connection counter, not identity data.
    (log/info "Authenticated client joined")
    ;; An edit made between joining the broadcasts and reading the graph would
    ;; reach this client twice, or not at all.
    (locking web.datascript/single-writer-guard
      (clients/add-client! channel session)
      (clients/send! channel (common-events/build-presence-session-id-event session-id))
      (send-graph! conn log channel position))
    (clients/send! channel
                   (common-events/build-presence-all-online-event (map public-session (clients/get-client-sessions))))
    (clients/broadcast! (common-events/build-presence-online-event (public-session session)))

    ;; confirm
    (common-events/build-event-accepted id)))


(defn- unauthenticated
  [_channel id _args]
  (log/warn "Rejected hello with no resolvable account")
  (common-events/build-event-rejected id
                                      "You shall not pass"
                                      {:auth-error :not-authenticated}))


(defn hello-handler
  "Accounts are mandatory - a connecting client must already have proved
  its identity via /auth/login or the OIDC flow (see
  athens.self-hosted.auth/active-session-user, the one function in this
  codebase allowed to resolve a trusted identity from a session -
  previously duplicated here as a private resolve-session-user, now
  shared) before its :presence/hello is accepted. There is no
  shared-password or anonymous fallback; a client with no resolvable,
  active account is rejected outright."
  [conn log secure-store channel http-session {:event/keys [id args]}]
  (if-let [session-user (auth/active-session-user secure-store http-session)]
    (valid-session conn log channel id args session-user)
    (unauthenticated channel id args)))


(defn update-handler
  [channel {:event/keys [id args]}]
  ;; Only a channel that :presence/hello registered has a session. Updating
  ;; the registry for any other channel would create its entry, and every
  ;; entry receives every broadcast: an unauthenticated socket would then be
  ;; sent all live edits.
  (if-let [{:keys [session-id]} (clients/get-client-session channel)]
    (let [args                  (select-keys args mutable-presence-fields)
          ;; Always build a new event with the session-id for this channel.
          ;; If the client sends a incorrect/spoofed session-id, it will be ignored.
          presence-update-event (common-events/build-presence-update-event session-id args)]
      (swap! clients/clients (fn [registry]
                               (if (contains? registry channel)
                                 (update registry channel merge args)
                                 registry)))
      (clients/broadcast! presence-update-event)
      (common-events/build-event-accepted id))
    (common-events/build-event-rejected id
                                        :introduce-yourself
                                        {:protocol-error :client-not-introduced})))


(defn goodbye-handler
  [session]
  (let [presence-offline-event (athens.common-events/build-presence-offline-event (public-session session))]
    (clients/broadcast! presence-offline-event)))


(defn presence-handler
  [conn log secure-store channel http-session {:event/keys [type] :as event}]
  (condp = type
    :presence/hello  (hello-handler conn log secure-store channel http-session event)
    ;; presence/goodbye is called on client close.
    :presence/update (update-handler channel event)))
