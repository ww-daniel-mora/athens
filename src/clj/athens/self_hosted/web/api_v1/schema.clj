(ns athens.self-hosted.web.api-v1.schema
  "HTTP-specific malli schemas for /api/v1 - request/response shapes that
  don't already exist anywhere, since athens.common-events.graph.schema
  describes the WS event/op *protocol* (validated there, at the WS
  boundary), not HTTP resource bodies.

  POST /api/v1/ops is the deliberate exception: its body schema is
  athens.common-events.graph.schema/atomic-op, reused directly rather
  than redeclared - that endpoint's entire reason for existing is
  accepting the *same* op vocabulary the WS protocol already speaks, so
  reusing its schema isn't a shortcut, it's the point: one vocabulary,
  two transports. Its response shape keeps
  its own :event/status convention (docs/adr/0002) rather than RFC 9457 -
  ops-response types that convention precisely, it doesn't replace it.

  Every other response is real and specific, not `any?` - see
  docs/adr/0003's 'real schema now' decision. `document` mirrors
  common-db/get-internal-representation's actual pull+postprocess
  pipeline field-for-field (block-document-pull-vector,
  node-document-pull-vector, add-property-map) rather than an
  approximation - :block/uid/:block/open? are genuinely optional because
  get-internal-representation's own remove-ks-on-match strips them in a
  documented case, not because this schema is hedging."
  (:require
    [athens.common-events.graph.schema :as graph-schema]
    [athens.common.telemetry-limits    :as telemetry-limits]))


(def ops-body
  "Reused, not redeclared - see namespace docstring."
  graph-schema/atomic-op)


(def ops-response
  "Mirrors common-events/build-event-accepted and build-event-rejected
  exactly - the two shapes exec! ever actually returns. :event/id is a
  real java.util.UUID (common.utils/gen-event-id is random-uuid), not a
  string - confirmed directly, not assumed, after an initial :string
  guess 500'd on real accepted-response coercion."
  [:or
   [:map
    [:event/id uuid?]
    [:event/status [:= :accepted]]
    [:event/seq pos-int?]]
   [:map
    [:event/id uuid?]
    [:event/status [:= :rejected]]
    [:reject/reason :string]
    [:reject/data [:maybe :map]]]])


(def problem-response
  "RFC 9457 Problem Details - see api-v1.problem and docs/adr/0004.
  :instance is optional; most /api/v1 errors don't need a per-occurrence
  reference."
  [:map
   [:type :string]
   [:title :string]
   [:status :int]
   [:detail :string]
   [:instance {:optional true} :string]])


(def account
  "The safe subset of a SecureStore account api-v1.actor/public-account
  ever attaches to a request or returns in a response - mirrors
  public-account-keys field-for-field (kept as a separate declaration,
  not a shared reference, so this namespace stays a pure data namespace
  with no dependency on auth/secure-store)."
  [:map
   [:user/uid :string]
   [:user/email :string]
   [:user/display-name :string]
   [:user/role [:enum :admin :member]]
   [:user/status [:enum :invited :active :revoked]]
   [:user/auth-method [:enum :password :oidc]]
   [:user/created-at {:optional true} :string]
   [:user/updated-at {:optional true} :string]
   [:user/revoked-at {:optional true} [:maybe :string]]])


(def uid-path
  [:map [:uid :string]])


(def title-path
  [:map [:title :string]])


(def version-path
  [:map [:title :string] [:seq pos-int?]])


(def versions-query
  [:map
   [:before {:optional true} pos-int?]
   [:limit {:optional true} [:int {:min 1 :max 200}]]])


(def version
  "A change to a page. The author and the time are not known of every one."
  [:map
   [:version/seq pos-int?]
   [:version/time [:maybe :int]]
   [:version/user [:maybe :string]]])


(def document
  "Recursive internal-representation page/block document - see this
  namespace's docstring. :block/children/:block/properties values are
  themselves documents (properties keyed by property-page title string,
  per common-db/add-property-map)."
  [:schema
   {:registry
    {::document
     [:map {:closed false}
      [:block/uid {:optional true} :string]
      [:block/string {:optional true} :string]
      [:block/open? {:optional true} :boolean]
      [:page/title {:optional true} :string]
      [:block/children {:optional true} [:vector [:ref ::document]]]
      [:block/properties {:optional true} [:map-of :string [:ref ::document]]]]}}
   ::document])


(def token-create-body
  [:map [:display-name {:optional true} [:maybe :string]]])


(def token-created
  "The one-time response - :token/value is never returned again by any
  other endpoint, matching secure-store/create-api-token!'s own contract."
  [:map
   [:token/uid :string]
   [:token/prefix :string]
   [:token/value :string]])


(def token
  [:map
   [:api-token/uid :string]
   [:api-token/prefix :string]
   [:api-token/display-name [:maybe :string]]
   [:api-token/status [:enum :active :revoked]]
   [:api-token/created-at :string]
   [:api-token/revoked-at [:maybe :string]]])


(def instance-features
  "The instance-wide feature flags, stored in a real server-side table
  rather than per-browser localStorage (:comments joined later - a shared
  collaborative feature like :reactions, not a personal display
  preference like Time Controls, which stays browser-local; :tasks was
  removed when Task became an ordinary user type, ADR-0008). Every
  logged-in user needs to read these to render UI correctly (Queries
  etc. gate rendering for everyone, not just admins), so this
  rides on /auth/session's 200 body rather than a second admin-only
  fetch - see session-response below and PATCH /admin/features's
  response (web/api_v1/instance_features.clj)."
  [:map
   [:queries :boolean]
   [:reactions :boolean]
   [:notifications :boolean]
   [:properties :boolean]
   [:cover-photo :boolean]
   [:comments :boolean]])


(def session-account
  "The deliberately narrow subset of an account login/session responses
  expose - just enough to render the signed-in UI chrome (name, role) -
  not the full `account` shape (email, status, auth-method, timestamps)
  those callers have no need for. Mirrors web/auth.clj's login-response
  field-for-field."
  [:map
   [:user/uid :string]
   [:user/display-name :string]
   [:user/role [:enum :admin :member]]])


(def session-response
  "GET /auth/session's 200 body - session-account plus :user/email and
  :user/auth-method (the Settings shell's Profile card needs these as
  read-only facts, unlike login/bootstrap/complete-invite's response,
  which stays the narrower session-account shape since :boot re-fetches
  this endpoint immediately after any of those anyway), whether OIDC/SMTP
  are configured, so the login screen and Members & invitations know
  whether to offer them, and the current instance-features values (not on
  the 401 body below - there's no pre-login UI that needs them)."
  (into session-account [[:user/email :string]
                         [:user/auth-method [:enum :password :oidc]]
                         [:oidc-enabled? :boolean]
                         [:smtp-enabled? :boolean]
                         [:instance-features instance-features]]))


(def session-unauthenticated-response
  "GET /auth/session's 401 body - a real RFC 9457 problem, with extension
  members (RFC 9457 explicitly allows these) the login screen needs to
  decide what to render: whether bootstrap is still available on a fresh
  instance, whether to offer an OIDC login button, and whether email
  invites are usable."
  (into problem-response [[:bootstrap-available? :boolean]
                          [:oidc-enabled? :boolean]
                          [:smtp-enabled? :boolean]]))


(def login-body
  [:map [:email :string] [:password :string]])


(def bootstrap-body
  [:map
   [:email :string]
   [:password :string]
   [:display-name :string]
   [:bootstrap-token {:optional true} [:maybe :string]]])


(def complete-invite-body
  [:map
   [:invite-token :string]
   [:email :string]
   [:display-name :string]
   [:password :string]])


(def invite
  "Mirrors secure_store.clj's private ->invite field-for-field - already a
  safe shape (no token_hash, that never leaves the SQL layer at all), not
  a filtered subset the way `account` is of the raw accounts row."
  [:map
   [:invite/uid :string]
   [:invite/reserved-user-uid [:maybe :string]]
   [:invite/kind [:enum :link :email]]
   [:invite/email [:maybe :string]]
   [:invite/role [:enum :admin :member]]
   [:invite/inviter-user-uid :string]
   [:invite/created-at :string]
   [:invite/expires-at :string]
   [:invite/consumed-at [:maybe :string]]
   [:invite/revoked-at [:maybe :string]]
   [:invite/email-delivery-status [:maybe [:enum :pending :sent :failed]]]
   [:invite/email-delivery-attempts [:maybe :int]]
   [:invite/email-delivered-at [:maybe :string]]
   [:invite/email-failed-at [:maybe :string]]
   [:invite/email-last-error-code [:maybe :string]]])


(def invite-created
  "201 body for every invite-creation route - :url is only present for
  link invites (the one-time raw secret, embedded in a URL the admin
  copies and shares themselves); email invites are delivered directly and
  never return the raw token over HTTP at all."
  [:map
   [:invite invite]
   [:url {:optional true} :string]])


(def invite-create-body
  "kind/role stay :string, not [:enum ...] - the handler does its own
  keyword conversion (kind) and defers to secure-store's own require-role
  (role), matching web/admin.clj's exact tolerance rather than risking a
  mismatch with reitit/malli's request-side keyword coercion behavior."
  [:map
   [:kind :string]
   [:role :string]
   [:email {:optional true} [:maybe :string]]])


(def directory-entry
  "The deliberately narrow shape secure-store/list-directory returns -
  just enough to render @mentions/assignee pickers, never email/status/
  auth-method (that's the admin listing's job, api-v1.admin/routes)."
  [:map
   [:user/uid :string]
   [:user/display-name :string]])


(def account-update-body
  "PATCH /users/:uid body - display-name and/or role, at least one
  expected but not Malli-enforced (an empty patch is a harmless no-op).
  role stays :string, not [:enum ...] - same tolerance as
  invite-create-body: secure-store's own require-role does the real
  validation, not reitit/malli coercion."
  [:map
   [:display-name {:optional true} :string]
   [:role {:optional true} :string]])


(def instance-status-response
  "GET /admin/instance's 200 body - admin-only facts about the running
  instance, none of them sensitive values themselves (booleans, a version
  string, a byte count, and a backend-type enum), just gated because
  they're operational detail no non-admin needs. :health exposes
  health/check's own {:datascript :op-log :secure-store} map directly
  rather than collapsing it into one boolean - a caller that only wants
  the aggregate can still (every? true? (vals health)) client-side."
  [:map
   [:version :string]
   [:oidc-enabled? :boolean]
   [:smtp-enabled? :boolean]
   [:assets-backend [:enum :disk :s3]]
   [:upload-limit-bytes :int]
   [:metrics-enabled? :boolean]
   [:health [:map
             [:datascript :boolean]
             [:op-log :boolean]
             [:secure-store :boolean]]]])


(def instance-features-update-body
  "PATCH /admin/features body - every flag optional, an empty patch is
  a harmless no-op (matches account-update-body's convention)."
  [:map
   [:queries {:optional true} :boolean]
   [:reactions {:optional true} :boolean]
   [:notifications {:optional true} :boolean]
   [:properties {:optional true} :boolean]
   [:cover-photo {:optional true} :boolean]
   [:comments {:optional true} :boolean]])


(def asset-created
  [:map
   [:asset/hash :string]
   [:asset/filename :string]
   [:asset/content-type :string]
   [:asset/size :int]])


(def hash-path
  [:map [:hash :string]])


(defn- at-most
  [field]
  [:string {:max (telemetry-limits/max-chars field)}])


(def telemetry-entry
  "One client-side warn/error signal, see docs/adr/0006 - bounded string
  lengths are the actual payload-size protection here, since this
  codebase has no global body-size middleware to fall back on."
  (into [:map
         [:level [:enum "warn" "error"]]
         [:message (at-most :message)]
         [:breadcrumbs {:optional true} [:vector {:max telemetry-limits/max-breadcrumbs} (at-most :breadcrumb)]]]
        (for [field [:stack :route :app-version :client-time :user-agent :event-id]]
          [field {:optional true} [:maybe (at-most field)]])))


(def telemetry-body
  [:map [:entries [:vector {:min 1 :max telemetry-limits/max-entries} telemetry-entry]]])


(def telemetry-accepted
  [:map [:ok :boolean] [:accepted :int]])


(def page-summary
  "The lighter shape GET /pages actually returns (common-db/get-all-pages,
  all-pages-pull-vector) - a raw pull, not get-internal-representation, so
  :node/title (not renamed to :page/title) and no :block/children."
  [:map
   [:block/uid :string]
   [:node/title :string]
   [:block/create {:optional true} [:map [:event/time [:map [:time/ts :int]]]]]
   [:block/edits {:optional true} [:vector [:map [:event/time [:map [:time/ts :int]]]]]]
   [:block/_refs {:optional true} [:vector [:map [:db/id :int]]]]])
