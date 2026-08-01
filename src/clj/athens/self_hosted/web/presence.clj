(ns athens.self-hosted.web.presence
  (:require
    [athens.common-events       :as common-events]
    [athens.common.logging      :as log]
    [athens.self-hosted.clients  :as clients]
    [athens.self-hosted.web.auth :as web.auth]
    [clojure.string              :as str]
    [datascript.core             :as d]))


(def supported-event-types
  #{:presence/hello
    :presence/update})


(defn- resolve-session-user
  "Resolves the connecting client's account from the HTTP session
  established at WS upgrade time (see web.clj's make-websocket-handler),
  re-checked live against conn rather than trusted from the session
  alone, so a revoked account loses access immediately instead of
  waiting for the session to expire. Returns nil for anonymous/legacy
  connections (no session, or no login has happened yet) - those keep
  going through the shared-password check below, unchanged."
  [conn http-session]
  (when-let [uid (:user/uid http-session)]
    (let [user (web.auth/user-by @conn :user/uid uid)]
      (when (= :active (:user/status user))
        user))))


(defn- valid-password
  [conn channel id {:keys [session-intro]} session-user]
  (let [username   (or (:user/display-name session-user) (:username session-intro))
        session-id (str (random-uuid))
        session    (cond-> (assoc session-intro :username username :session-id session-id)
                     session-user (assoc :user/uid  (:user/uid session-user)
                                         :user/role (:user/role session-user)))]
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


(defn- invalid-password
  [channel id {:keys [username]}]
  (log/warn channel "Invalid password in hello for username:" username)
  (common-events/build-event-rejected id
                                      "You shall not pass"
                                      {:password-error :invalid-password}))


(defn hello-handler
  "A resolved, active account from the HTTP session (see
  resolve-session-user) is trusted outright - the client already proved
  its identity via /auth/login or the OIDC flow, so the legacy
  shared-password check is skipped for it. Without one (no session, or
  the deployment hasn't set up accounts at all), falls back to today's
  shared-password + client-supplied-username behaviour unchanged."
  [conn server-password channel http-session {:event/keys [id args]}]
  (let [{:keys [password]} args
        session-user       (resolve-session-user conn http-session)]
    (if (or session-user
            (str/blank? server-password)
            (= server-password password))
      (valid-password conn channel id args session-user)
      (invalid-password channel id args))))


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
  [conn server-password channel http-session {:event/keys [type] :as event}]
  (condp = type
    :presence/hello  (hello-handler conn server-password channel http-session event)
    ;; presence/goodbye is called on client close.
    :presence/update (update-handler channel event)))
