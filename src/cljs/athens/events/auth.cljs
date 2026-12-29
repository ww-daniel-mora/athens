(ns athens.events.auth
  "`re-frame` events and subs for what Settings does with accounts: the profile, the
  admin's members and invites, the switches of the instance, its status, and API tokens.
  Who is signed in is in `athens.features.session.core`, and logging in and out in
  `athens.features.login.core`. See docs/AUTH_DESIGN.md."
  (:require
    [athens.features.session.core :as session]
    [athens.lib.wire.core         :as wire]
    [re-frame.core                :as rf]))


(defn- keywords
  "Text that says which of a few things something is, as keywords."
  [entity & names]
  (reduce (fn [entity name] (cond-> entity (get entity name) (update name keyword))) entity names))


(defn- read-invite
  [json]
  (keywords (wire/internal "invite" json) :invite/kind :invite/role :invite/email-delivery-status))


(defn- read-token
  [json]
  (keywords (wire/internal "token" json) :token/access :token/status))


;; Every /api/v1 error body is an RFC 9457 Problem Details map ({:type :title :status
;; :detail ...}, see web/api_v1/problem.clj). :detail is the one for people.
(defn- failure-text
  [{:keys [body]}]
  (or (:detail body) "Something went wrong."))


;; Subs

(rf/reg-sub
  :auth/error
  (fn [db _]
    (:auth/error db)))


(rf/reg-sub
  :auth/users
  (fn [db _]
    (:auth/users db)))


(rf/reg-sub
  :auth/invites
  (fn [db _]
    (:auth/invites db)))


(rf/reg-sub
  :auth/just-created-invite-url
  (fn [db _]
    (:auth/just-created-invite-url db)))


(rf/reg-sub
  :auth/tokens
  (fn [db _]
    (:auth/tokens db)))


;; The raw token value is only ever present in this one response, right
;; after creation - never returned by GET /api/tokens or logged anywhere
;; server-side. Held here purely for the one-time "copy this now" UI;
;; :auth/token-value-dismissed clears it once the caller has seen it.
(rf/reg-sub
  :auth/just-created-token
  (fn [db _]
    (:auth/just-created-token db)))


;; Connecting an account with a password to single sign-on, from Settings

(rf/reg-fx
  :auth/leave-for-provider!
  (fn [_]
    (.assign js/location "/oidc/login")))


(rf/reg-sub
  :auth/connect-error
  (fn [db _]
    (:auth/connect-error db)))


(rf/reg-event-fx
  :auth/connect!
  (fn [{:keys [db]} [_ password]]
    {:db  (dissoc db :auth/connect-error)
     :api {:method     :post
           :path       "/auth/connect"
           :body       {:password password}
           :on-success [:auth/connect-allowed]
           :on-failure [:auth/connect-refused]}}))


(rf/reg-event-fx
  :auth/connect-allowed
  (fn [_ _]
    {:auth/leave-for-provider! true}))


(rf/reg-event-db
  :auth/connect-refused
  (fn [db [_ response]]
    (assoc db :auth/connect-error (failure-text response))))


(rf/reg-event-fx
  :auth/update-profile!
  (fn [{:keys [db]} [_ display-name]]
    {:db   (dissoc db :auth/error)
     :api {:method     :patch
           :path       (str "/users/" (:user/uid (session/me db)))
           :body       {:display-name display-name}
           :read       session/read-account
           :on-success [:auth/profile-updated]
           :on-failure [:auth/request-failed]}}))


(rf/reg-event-fx
  :auth/profile-updated
  (fn [{:keys [db]} [_ user]]
    {:db       (session/account-changed db user)
     :dispatch [:users/fetch-directory!]}))


;; What a form in Settings shows when the server refuses

(rf/reg-event-db
  :auth/request-failed
  (fn [db [_ response]]
    (assoc db :auth/error (failure-text response))))


;; Admin actions

(rf/reg-event-fx
  :auth/fetch-users!
  (fn [_ _]
    {:api {:path       "/admin/users"
           :all?       true
           :read       session/read-account
           :on-success [:auth/users-fetched]
           :on-failure [:auth/request-failed]}}))


(rf/reg-event-db
  :auth/users-fetched
  (fn [db [_ users]]
    (assoc db :auth/users users)))


(rf/reg-event-fx
  :auth/fetch-invites!
  (fn [_ _]
    {:api {:path       "/admin/invites"
           :all?       true
           :read       read-invite
           :on-success [:auth/invites-fetched]
           :on-failure [:auth/request-failed]}}))


(rf/reg-event-db
  :auth/invites-fetched
  (fn [db [_ invites]]
    (assoc db :auth/invites invites)))


(rf/reg-event-fx
  :auth/invite!
  (fn [{:keys [db]} [_ kind email role]]
    {:db   (dissoc db :auth/error)
     :api {:method     :post
           :path       "/admin/invites"
           :body       (cond-> {:kind kind :role role}
                         (= kind "email") (assoc :email email))
           :on-success [:auth/invite-created]
           :on-failure [:auth/request-failed]}}))


(rf/reg-event-fx
  :auth/invite-created
  (fn [{:keys [db]} [_ {:keys [url]}]]
    ;; A deployment without ATHENS_PUBLIC_URL returns a same-origin relative
    ;; link. Resolve it here so the admin always copies a shareable absolute
    ;; URL; email invitations still require ATHENS_PUBLIC_URL server-side.
    {:db       (cond-> db url (assoc :auth/just-created-invite-url
                                     (.-href (js/URL. url (.-origin js/location)))))
     :dispatch [:auth/fetch-invites!]}))


(rf/reg-event-db
  :auth/invite-url-dismissed
  (fn [db _]
    (dissoc db :auth/just-created-invite-url)))


(rf/reg-event-fx
  :auth/revoke-invite!
  (fn [{:keys [db]} [_ uid]]
    {:db   (dissoc db :auth/error)
     :api {:method     :delete
           :path       (str "/admin/invites/" uid)
           :on-success [:auth/fetch-invites!]
           :on-failure [:auth/request-failed]}}))


(rf/reg-event-fx
  :auth/resend-invite!
  (fn [{:keys [db]} [_ uid]]
    {:db   (dissoc db :auth/error)
     :api {:method     :post
           :path       (str "/admin/invites/" uid "/resend")
           :on-success [:auth/fetch-invites!]
           :on-failure [:auth/request-failed]}}))


(rf/reg-event-fx
  :auth/update-role!
  (fn [{:keys [db]} [_ uid role]]
    {:db   (dissoc db :auth/error)
     :api {:method     :patch
           :path       (str "/users/" uid)
           :body       {:role role}
           :on-success [:auth/fetch-users!]
           :on-failure [:auth/request-failed]}}))


(rf/reg-event-fx
  :auth/revoke!
  (fn [{:keys [db]} [_ uid]]
    {:db   (dissoc db :auth/error)
     :api {:method     :delete
           :path       (str "/users/" uid)
           :on-success [:auth/fetch-users!]
           :on-failure [:auth/request-failed]}}))


(rf/reg-event-fx
  :auth/update-instance-feature!
  (fn [{:keys [db]} [_ flag enabled?]]
    {:db   (dissoc db :auth/error)
     :api {:method     :patch
           :path       "/admin/features"
           :body       {flag enabled?}
           :on-success [:auth/instance-features-updated]
           :on-failure [:auth/request-failed]}}))


(rf/reg-event-db
  :auth/instance-features-updated
  (fn [db [_ features]]
    (session/parts-changed db features)))


;; Instance status - version/OIDC/SMTP/assets/metrics/component-health facts
;; for the Administration tab's Instance card. Fetched on that card's own
;; mount (see settings.cljs's instance-comp), not on every session load -
;; nobody but an admin actually viewing that card needs it.

(rf/reg-sub
  :admin/instance-status
  (fn [db _]
    (:admin/instance-status db)))


(rf/reg-event-fx
  :admin/fetch-instance-status!
  (fn [_ _]
    {:api {:path       "/admin/instance"
           :on-success [:admin/instance-status-fetched]
           :on-failure [:auth/request-failed]}}))


(rf/reg-event-db
  :admin/instance-status-fetched
  (fn [db [_ status]]
    (assoc db :admin/instance-status status)))


;; Personal Access Tokens - self-service, session-cookie authenticated
;; (see web/tokens.clj) - every account manages its own, not an admin
;; action, unlike the user-management events above.

(rf/reg-event-fx
  :auth/fetch-tokens!
  (fn [_ _]
    {:api {:path       "/tokens"
           :all?       true
           :read       read-token
           :on-success [:auth/tokens-fetched]
           :on-failure [:auth/request-failed]}}))


(rf/reg-event-db
  :auth/tokens-fetched
  (fn [db [_ tokens]]
    (assoc db :auth/tokens tokens)))


(rf/reg-event-fx
  :auth/create-token!
  (fn [{:keys [db]} [_ display-name access]]
    {:db   (dissoc db :auth/error)
     :api {:method     :post
           :path       "/tokens"
           :body       {:display-name display-name :access access}
           :read       read-token
           :on-success [:auth/token-created]
           :on-failure [:auth/request-failed]}}))


(rf/reg-event-fx
  :auth/token-created
  (fn [{:keys [db]} [_ token]]
    {:db       (assoc db :auth/just-created-token token)
     :dispatch [:auth/fetch-tokens!]}))


(rf/reg-event-db
  :auth/token-value-dismissed
  (fn [db _]
    (dissoc db :auth/just-created-token)))


(rf/reg-event-fx
  :auth/revoke-token!
  (fn [{:keys [db]} [_ uid]]
    {:db   (dissoc db :auth/error)
     :api {:method     :delete
           :path       (str "/tokens/" uid)
           :on-success [:auth/fetch-tokens!]
           :on-failure [:auth/request-failed]}}))
