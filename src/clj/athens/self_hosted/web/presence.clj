(ns athens.self-hosted.web.presence
  (:require
    [athens.common-events       :as common-events]
    [athens.common.logging      :as log]
    [athens.self-hosted.clients  :as clients]
    [athens.self-hosted.web.auth :as web.auth]
    [datascript.core             :as d]))


(def supported-event-types
  #{:presence/hello
    :presence/update})


(defn- resolve-session-user
  "Resolves the connecting client's account from the HTTP session
  established at WS upgrade time (see web.clj's make-websocket-handler),
  re-checked live against conn rather than trusted from the session
  alone, so a revoked account loses access immediately instead of
  waiting for the session to expire. Returns nil when there's no
  resolvable, active account - callers must treat that as a hard
  rejection, not a fallback to anonymous access. See docs/AUTH_DESIGN.md:
  accounts are mandatory, not optional."
  [conn http-session]
  (when-let [uid (:user/uid http-session)]
    (let [user (web.auth/user-by @conn :user/uid uid)]
      (when (= :active (:user/status user))
        user))))


(defn- valid-session
  [conn channel id {:keys [session-intro]} session-user]
  (let [username   (:user/display-name session-user)
        session-id (str (random-uuid))
        session    (assoc session-intro
                          :username   username
                          :session-id session-id
                          :user/uid   (:user/uid session-user)
                          :user/role  (:user/role session-user))]
    (log/info "New Client Intro:" session)
    (clients/add-client! channel session)
    (clients/send! channel (common-events/build-presence-session-id-event session-id))
    (let [datoms (map ; Convert Datoms to just vectors.
                  (comp vec seq)
                  (d/datoms @conn :eavt))]
      (log/debug "Sending" (count datoms) "eavt to" (pr-str username))
      (clients/send! channel
                     (common-events/build-db-dump-event datoms)))
    (clients/send! channel
                   (common-events/build-presence-all-online-event (clients/get-client-sessions)))
    (clients/broadcast! (common-events/build-presence-online-event session))

    ;; confirm
    (common-events/build-event-accepted id)))


(defn- unauthenticated
  [channel id {:keys [username]}]
  (log/warn channel "Rejected hello with no resolvable account for username:" username)
  (common-events/build-event-rejected id
                                      "You shall not pass"
                                      {:auth-error :not-authenticated}))


(defn hello-handler
  "Accounts are mandatory - a connecting client must already have proved
  its identity via /auth/login or the OIDC flow (see resolve-session-user)
  before its :presence/hello is accepted. There is no shared-password or
  anonymous fallback; a client with no resolvable, active account is
  rejected outright."
  [conn channel http-session {:event/keys [id args]}]
  (if-let [session-user (resolve-session-user conn http-session)]
    (valid-session conn channel id args session-user)
    (unauthenticated channel id args)))


(defn update-handler
  [channel {:event/keys [id args]}]
  (let [{:keys [session-id]}  (clients/get-client-session channel)
        ;; Always build a new event with the session-id for this channel.
        ;; If the client sends a incorrect/spoofed session-id, it will be ignored.
        presence-update-event (common-events/build-presence-update-event session-id args)]
    (swap! clients/clients update channel merge args)
    (clients/broadcast! presence-update-event)
    (common-events/build-event-accepted id)))


(defn goodbye-handler
  [session]
  (let [presence-offline-event (athens.common-events/build-presence-offline-event session)]
    (clients/broadcast! presence-offline-event)))


(defn presence-handler
  [conn channel http-session {:event/keys [type] :as event}]
  (condp = type
    :presence/hello  (hello-handler conn channel http-session event)
    ;; presence/goodbye is called on client close.
    :presence/update (update-handler channel event)))
