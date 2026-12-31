(ns athens.self-hosted.web.api-v1.schema
  "What the API sends and receives, under its public names. The operations are in
  `ops` and the form of lists is in `collection`.

  The reference is made from these, so a description here is read by everyone who
  uses the API."
  (:require
    [athens.common.telemetry-limits    :as telemetry-limits]
    [athens.features.graph-access.core :as graph-access]
    [athens.lib.problem.core           :as problem])
  (:import
    (java.time
      Instant)
    (java.time.format
      DateTimeParseException)))


(defn named
  "The schema with a name in the reference, where clients get a type of that name."
  [name schema]
  [:schema {:registry {name schema}} [:ref name]])


(def ^:private time-text
  [:string {:description "Like `2026-01-31T12:00:00Z`."}])


(def time-asked
  "A time in a request."
  [:and
   {:description "Like `2026-01-31T12:00:00Z`." :json-schema/type "string" :json-schema/format "date-time"}
   :string
   [:fn {:error/message "should be a time like 2026-01-31T12:00:00Z"}
    (fn [text]
      (try (.toEpochMilli (Instant/parse text)) true
           (catch DateTimeParseException _ false)
           ;; Too far away to count in ms.
           (catch ArithmeticException _ false)))]])


;; Errors

(def problem
  "Every error. The form is that of RFC 9457."
  (named "Problem" problem/fields))


(def ^:private problem-descriptions
  {400 "The request does not have the right form."
   401 "Not signed in, or the token is not valid."
   403 "This account may not do that, or not with this token."
   404 "There is no such thing."
   409 "This does not go together with how things are now."
   413 "What you sent is too large."
   415 "Files of this kind are not taken."
   429 "Too many tries. The `Retry-After` header says how many seconds to wait."
   502 "A service that Athens uses did not take what Athens sent."
   503 "Something that Athens needs did not answer. A change may have been made: look, or send operations again with the same `id`."})


(defn problems
  "The responses of a route for these statuses."
  [& statuses]
  (into {} (map (fn [status] [status {:body problem :description (problem-descriptions status)}])) statuses))


;; What is asked for in the address

(def uid-path
  [:map [:uid :string]])


(def title-path
  [:map [:title {:description "The title, encoded for an address."} :string]])


(def version-path
  (conj title-path [:seq {:description "The `seq` of a change."} pos-int?]))


(def hash-path
  [:map [:hash :string]])


;; Pages and blocks

(def ^:private child-count
  [:childCount {:description "How many blocks are right under it, the values of its properties too. `GET /blocks` with a centre finds them."} :int])


(def page-summary
  (named "Page"
         [:map
          [:uid :string]
          [:title :string]
          [:createdAt [:maybe time-text]]
          [:editedAt [:maybe time-text]]
          [:linkCount {:description "How many blocks link to it."} :int]
          child-count
          [:distance {:optional true :description "With `near`: how many links it is away."} :int]]))


(def page-then
  (named "PageThen"
         [:map
          [:uid :string]
          [:title {:description "The title that it had."} :string]
          child-count]))


(def ^:private page-named
  [:map [:uid :string] [:title :string]])


(def link
  (named "Link"
         [:map
          [:from {:description "The page that links."} page-named]
          [:to {:description "The page that it links to."} page-named]
          [:blocks {:description "How many blocks of the one page have the link."} pos-int?]]))


(def ^:private property-name
  [:property {:optional true :description "The property of the one above that it is the value of."} :string])


(def ^:private block-fields
  [:map
   [:uid :string]
   [:string {:description "Its text."} :string]
   [:open {:description "False for a block that is folded."} :boolean]
   [:created {:description "Null when it is not known."} [:maybe time-text]]
   [:edited {:description "The last time. Null when it is not known."} [:maybe time-text]]
   [:page page-named]
   [:parent {:description "The uid of the block or page that it is right under."} :string]
   property-name
   child-count])


(def block
  (named "Block" block-fields))


(def found-block
  (named "FoundBlock"
         (conj block-fields
               [:path {:optional    true
                       :description "Without a centre: the blocks that it is under, from the top of the page."}
                [:vector [:map [:uid :string] [:string :string] property-name]]]
               [:score {:optional true :description "With `like`: how close it is to the text, from 0 to 1."} :double]
               [:distance {:optional true :description "With a centre: how many links it is away."} :int]
               [:depth {:optional    true
                        :description "With a centre: how many levels it is under its page, or under the block that is the centre."}
                :int])))


(def page-or-block
  "The one with a `title` is a page."
  [:or page-summary block])


(def version
  (named "Change"
         [:map
          [:seq {:description "Its place in the history of the graph."} pos-int?]
          [:time {:description "Null for a change of which it is not known."} [:maybe time-text]]
          [:user {:description "The uid of who made it. Null when it is not known."} [:maybe :string]]]))


;; People

(def ^:private role
  [:enum "admin" "member"])


(def ^:private photo-id
  [:maybe {:description "The id of their photo, for `/users/{uid}/photos/{photo}`. Another photo has another id. Null when they have none."} :string])


(def directory-entry
  (named "User"
         [:map
          [:uid :string]
          [:displayName :string]
          [:photo photo-id]]))


(def photo-path
  [:map [:uid {:description "The uid of the person."} :string] [:photo {:description "The id of the photo."} :string]])


(def ^:private account-fields
  [:map
   [:uid :string]
   [:email :string]
   [:displayName :string]
   [:role role]
   [:adminByGroup {:description "Whether a group of single sign-on makes them an admin. They are one for as long as they are in it."} :boolean]
   [:status [:enum "invited" "active" "revoked"]]
   [:authMethod {:description "How this person signs in."} [:enum "password" "oidc"]]
   [:createdAt time-text]
   [:updatedAt time-text]
   [:revokedAt [:maybe time-text]]])


(def account
  (named "Account" account-fields))


(def my-account
  (named "MyAccount"
         (conj account-fields
               [:access {:optional    true
                         :description "With a token: what it can do with the graph. `write` includes `read`."}
                [:enum "read" "write"]])))


(def account-update-body
  [:map
   [:displayName {:optional true} :string]
   [:role {:optional true :description "Only an admin can change this."} role]])


(def ^:private invite-fields
  [:map
   [:uid :string]
   [:kind {:description "With a link that you pass on, or by an email that Athens sends."} [:enum "link" "email"]]
   [:role role]
   [:graphUid {:description "The graph that the new account is in."} :string]
   [:graphName :string]
   [:email [:maybe :string]]
   [:reservedUserUid {:description "The uid that the new user will have."} [:maybe :string]]
   [:inviterUserUid :string]
   [:createdAt time-text]
   [:expiresAt time-text]
   [:consumedAt {:description "When it was used."} [:maybe time-text]]
   [:revokedAt [:maybe time-text]]
   [:emailDeliveryStatus [:maybe [:enum "pending" "sent" "failed"]]]
   [:emailDeliveryAttempts [:maybe :int]]
   [:emailDeliveredAt [:maybe time-text]]
   [:emailFailedAt [:maybe time-text]]
   [:emailLastErrorCode [:maybe :string]]])


(def invite
  (named "Invite" invite-fields))


(def invite-created
  (named "NewInvite"
         (conj invite-fields
               [:url {:optional    true
                      :description "The link to pass on. Only this answer has it, and only for an invite with a link."}
                :string])))


(def invite-create-body
  [:map
   [:kind [:enum "link" "email"]]
   [:role role]
   [:email {:optional true :description "Whom to send it to, for an invite by email."} [:maybe :string]]
   [:graph {:description "The uid of the graph that the new account is in, and no other. You must own it."} :string]])


;; Graphs

(def ^:private graph-name
  [:string {:min 1 :max 60}])


(def ^:private graph-color
  (into [:enum] (map name) graph-access/colors))


(def ^:private graph-role
  [:enum "owner" "member"])


(def ^:private agent-access
  [:enum "none" "read" "write"])


(def graph
  (named "Graph"
         [:map
          [:uid :string]
          [:name graph-name]
          [:color graph-color]
          [:role {:description "What you are in it. An `owner` can change its name and color, and who is in it."} graph-role]
          [:agentAccess {:description "What your agents, which are your tokens, may do in it. `write` includes `read`."} agent-access]
          [:address {:description "Where a browser opens it. The API of the graph is there too: `api/v1` after this address."} :string]
          [:people {:description "Everyone who is in it, you too. All of them can read and change everything in it."}
           [:vector [:map
                     [:uid :string]
                     [:displayName :string]
                     [:photo photo-id]
                     [:role graph-role]
                     [:fromGroups {:optional true :description "Which of `groups` the person is in. Only an owner sees this."} [:vector :string]]]]]
          [:groups {:optional true :description "The groups of single sign-on that can use it. Only an owner sees this."}
           [:vector [:map
                     [:uid {:description "Names the group in this graph."} :string]
                     [:name :string]
                     [:people {:description "How many people here are in the group, as far as Athens knows."} :int]]]]]))


(def graph-summary
  (named "GraphSummary"
         [:map
          [:uid :string]
          [:name graph-name]
          [:color graph-color]
          [:owners {:description "None when the last one has no account any more."} [:vector directory-entry]]
          [:blocks {:description "How many blocks it has. Null when that is not known now."} [:maybe :int]]]))


(def graph-owner-body
  [:map [:user {:description "The uid of someone who is in the graph."} :string]])


(def agent-access-body
  [:map [:access agent-access]])


(def graph-person-path
  [:map [:uid :string] [:user {:description "The uid of the person."} :string]])


(def graph-person-body
  [:map [:email {:description "The email address of their account."} :string]])


(def group
  (named "Group"
         [:map [:name {:description "As the provider writes it."} :string]]))


(def graph-group-path
  [:map [:uid :string] [:group {:description "The `uid` of the group in this graph."} :string]])


(def graph-group-body
  [:map [:name {:description "The name of the group, exactly as the provider writes it."} [:string {:min 1 :max 200}]]])


(def graph-role-body
  [:map [:role graph-role]])


(def graph-create-body
  [:map [:name graph-name] [:color graph-color]])


(def graph-update-body
  [:map [:name {:optional true} graph-name] [:color {:optional true} graph-color]])


;; Tokens

(def ^:private token-access
  [:access {:description "What it can do with pages, blocks and files. `write` includes `read`. No token can change accounts, invites, tokens or settings."}
   [:enum "read" "write"]])


(def ^:private token-fields
  [:map
   [:uid :string]
   [:prefix {:description "How the token begins, to tell it from others."} :string]
   [:displayName [:maybe :string]]
   token-access
   [:status [:enum "active" "revoked"]]
   [:createdAt time-text]
   [:revokedAt [:maybe time-text]]
   [:lastUsedAt {:description "To the minute. Null for a token that was not used."} [:maybe time-text]]])


(def connected-agent
  (named "Agent" [:map
                  [:client {:description "The id that the sign-in provider has for the agent. Empty when the provider does not say it."} :string]
                  [:name {:description "What the agent calls itself."} [:maybe :string]]
                  [:access [:enum "read" "write"]]
                  [:lastUsedAt time-text]]))


(def token
  (named "Token" token-fields))


(def token-created
  (named "NewToken" (conj token-fields [:value {:description "The token itself. Only this answer has it."} :string])))


(def token-create-body
  [:map
   [:displayName {:optional true} [:maybe :string]]
   token-access])


;; Dictation

(def transcription
  (named "Transcription" [:map [:text {:description "What was said, on one line. Empty when nobody spoke."} :string]]))


;; Mentions

(def mentions-body
  [:map
   [:text {:description "For example what someone has dictated."} [:string {:min 1 :max 20000}]]])


(def mentions
  (named "Mentions"
         [:map
          [:mentions
           [:sequential
            [:map
             [:title {:description "The title of the page."} :string]
             [:start {:description "Where the text says it, counted in UTF-16 code units, as in JavaScript."} :int]
             [:end {:description "Where that ends."} :int]
             [:sure {:description "Whether the text has the title, or words that a link in the graph shows for the page. If not, it says something close in other words."} :boolean]]]]]))


(def suggested-pages
  (named "SuggestedPages"
         [:map
          [:pages
           [:sequential
            [:map
             [:title {:description "The title that the page would get."} :string]
             [:start {:description "Where the text says it, counted in UTF-16 code units, as in JavaScript."} :int]
             [:end {:description "Where that ends."} :int]]]]]))


;; Writing

(def rewrite-body
  [:map
   [:kind {:description "`cleanUp` corrects the text and keeps its words. `summary` says it in a sentence or two."}
    [:enum "cleanUp" "summary"]]
   [:text [:and [:string {:min 1 :max 20000}] [:re #"\S"]]]])


(def rewrite
  (named "Rewrite" [:map [:text {:description "The new text. On one line when the old one was."} :string]]))


;; Asking

(def question
  [:map
   [:question [:and [:string {:min 1 :max 1000}] [:re #"\S"]]]
   [:before {:optional    true
             :description "The answer before. The model then looks further for a fuller one, which takes longer."}
    [:map
     [:text [:string {:min 1 :max 10000}]]
     [:blocks {:description "The uids of its `blocks`."} [:sequential {:max 200} [:string {:min 1 :max 200}]]]]]
   [:today {:optional    true
            :description "The day it is for whoever asks, like `June 30, 2026`. The day in UTC when you leave it out."}
    [:string {:min 1 :max 40}]]])


(def answer
  (named "Answer"
         [:map
          [:text {:description "A few sentences. A number in square brackets, like `[1]`, says from which of the `blocks` a statement is. Null when nothing in the graph fits the question."}
           [:maybe :string]]
          [:blocks {:description "The blocks that the numbers are for, in their order from 1."} [:sequential block]]
          [:model {:description "The name of the language model that answered."} :string]]))


;; Signing in

(def ^:private features
  [:queries :reactions :notifications :properties :coverPhoto :comments])


(def instance-features
  (named "Features" (into [:map {:description "Which parts of Athens are on, for everyone."}]
                          (map (fn [feature] [feature :boolean]))
                          features)))


(def instance-features-update-body
  (into [:map] (map (fn [feature] [feature {:optional true} :boolean])) features))


(def session
  (named "Session"
         [:map
          [:user account]
          [:instanceFeatures instance-features]
          [:oidcEnabled {:description "Whether people can sign in with another service."} :boolean]
          [:groupsEnabled {:description "Whether that service, or a directory, says what groups people are in."} :boolean]
          [:directoryEnabled {:description "Whether a directory says, with SCIM or LDAP, who has an account and what groups there are."} :boolean]
          [:signUpEnabled {:description "Whether everyone whom that service lets in gets an account when they first sign in."} :boolean]
          [:smtpEnabled {:description "Whether Athens can send invites by email."} :boolean]
          [:transcriptionEnabled {:description "Whether Athens can turn speech into text."} :boolean]
          [:searchByMeaningEnabled {:description "Whether Athens can find blocks by what they mean, with `like`."} :boolean]
          [:textCleanupEnabled {:description "Whether Athens can write a text again."} :boolean]
          [:pageSuggestionsEnabled {:description "Whether Athens can suggest new pages for a text."} :boolean]
          [:ask {:description "Who answers questions about a graph that you opened to agents. Null when nobody does."}
           [:maybe [:map
                    [:model {:description "The name of the language model."} :string]
                    [:host {:description "Where it runs, which is where a question and the blocks that fit it go."} :string]]]]]))


(def session-missing
  "RFC 9457 lets a problem have more fields. These are what a page to sign in needs."
  (named "NoSession"
         (conj problem/fields
               [:bootstrapAvailable {:description "Whether the first account is still to be made."} :boolean]
               [:oidcEnabled :boolean]
               [:smtpEnabled :boolean])))


(def login-body
  [:map [:email :string] [:password :string]])


(def connect-body
  [:map [:password {:description "The password of the account that is signed in."} :string]])


(def bootstrap-body
  [:map
   [:email :string]
   [:password :string]
   [:displayName :string]
   [:bootstrapToken {:optional true :description "The setup token from the log of the server."} [:maybe :string]]])


(def complete-invite-body
  [:map
   [:inviteToken {:description "The last part of the link in the invite."} :string]
   [:email :string]
   [:displayName :string]
   [:password :string]])


;; The server

(def ^:private ai-service-state
  [:enum "answers" "refusesKey" "noAnswer" "off"])


(defn- changed
  [& settings]
  [:changed {:description "What an admin changed here. The rest is as the configuration of the server says."}
   [:vector (into [:enum] settings)]])


(def ^:private address
  [:address {:description "Without a user, a password or a query. Null when the configuration has none."} [:maybe :string]])


(def ^:private model-setup
  [:map [:model :string] address])


(def ^:private changeable-model
  "It is off until it has an address and a model."
  [[:model [:maybe :string]]
   address
   [:hasKey {:description "Whether Athens sends it a key."} :boolean]
   [:provider {:description "The id of the provider in use. Null for the one of the configuration."} [:maybe :string]]
   [:providers {:description "The one of the configuration, without an id and a name, then those that an admin added."}
    [:vector [:map
              [:id [:maybe :string]]
              [:name [:maybe :string]]
              [:model [:maybe :string]]
              address
              [:hasKey :boolean]]]]
   [:choices {:description "Outside services that the configuration suggests to add. Nothing goes to them before."}
    [:vector [:map [:name :string] address [:model :string]]]]])


(def ^:private setup-map
  [:map {:description "The configuration of the server, with what an admin changed. Null for what is off or not set. Never holds a password, a key or a token."}
   [:languageModel (conj (into [:map] changeable-model)
                         [:textCleanup {:description "Whether it cleans up and summarizes texts."} :boolean]
                         [:pageSuggestions {:description "Whether it suggests new pages after a dictation."} :boolean]
                         [:ask {:description "Whether it answers questions. Null without Athens' own MCP server, which it needs for that."} [:maybe :boolean]]
                         (changed "address" "model" "key" "textCleanup" "pageSuggestions" "ask"))]
   [:transcription (conj (into [:map] changeable-model) (changed "address" "model" "key"))]
   [:embeddings {:description "For the search by meaning."} [:maybe model-setup]]
   [:singleSignOn [:maybe [:map address
                           [:signUp {:description "Whether everyone whom it lets in gets an account."} :boolean]]]]
   [:directory {:description "What says who has an account and what groups there are."}
    [:maybe [:map [:kind [:enum "scim" "ldap"]] address]]]
   [:email {:description "For invites. It is off until it has an address, a sender and a public address."}
    [:map address
     [:sender [:maybe :string]]
     [:publicUrl {:description "Where people reach Athens. A link in an email starts with it."} [:maybe :string]]
     [:username [:maybe :string]]
     [:hasPassword :boolean]
     (changed "address" "sender" "publicUrl" "username" "password")]]
   [:files {:description "Where they are, when they are in S3."}
    [:map address [:bucket [:maybe :string]]]]
   [:notes {:description "The Fluree server with the graphs. Null when they are only in memory."}
    [:maybe [:map address [:ledger {:description "That of the first graph."} :string]]]]
   [:encrypted {:description "Whether Athens encrypts what it keeps on its disk."} :boolean]])


(def setup
  (named "Setup" setup-map))


(def ^:private one-line
  [:maybe [:re #"^[^\x00-\x1f\x7f]{1,2000}$"]])


(def ^:private changed-model
  [[:address {:optional true} one-line]
   [:model {:optional true} one-line]
   [:key {:optional true :description "For a service that asks for one."} one-line]
   [:provider {:optional true :description "The id of the provider to use. Null for the one of the configuration, which the address, the model and the key are always for."} one-line]])


(def setup-body
  [:map
   [:languageModel {:optional true}
    (into [:map] (concat changed-model
                         (for [job [:textCleanup :pageSuggestions :ask]]
                           [job {:optional true} [:maybe :boolean]])))]
   [:transcription {:optional true} (into [:map] changed-model)]
   [:email {:optional true}
    (into [:map] (for [setting [:address :sender :publicUrl :username :password]]
                   [setting {:optional true} one-line]))]])


(def ^:private some-line
  (second one-line))


(def provider-body
  [:map
   [:service [:enum "languageModel" "transcription"]]
   [:name some-line]
   [:address some-line]
   [:model some-line]
   [:key {:optional true :description "For a service that asks for one."} one-line]])


(def provider-change-body
  [:map
   [:address {:optional true} some-line]
   [:model {:optional true} some-line]
   [:key {:optional true :description "Null takes it away."} one-line]])


(def instance
  (named "Instance"
         [:map
          [:version :string]
          [:oidcEnabled :boolean]
          [:smtpEnabled :boolean]
          [:assetsBackend {:description "Where files are kept."} [:enum "disk" "s3"]]
          [:uploadLimitBytes :int]
          [:metricsEnabled :boolean]
          [:health {:description "Which parts of the server work."}
           [:map
            [:datascript {:description "The graph in memory."} :boolean]
            [:opLog {:description "The history of the graph, in Fluree."} :boolean]
            [:secureStore {:description "Accounts and tokens."} :boolean]]]
          [:aiServices {:description "How each service that runs a model meets a small request from this server: `answers`, `refusesKey` for its key or the lack of one, `noAnswer`, or `off` when none is set up. `answers` does not show that its model works. Without them the rest of Athens works."}
           [:map
            [:languageModel ai-service-state]
            [:transcription ai-service-state]
            [:embeddings {:description "For the search by meaning."} ai-service-state]]]
          [:setup setup]]))


(def asset-created
  (named "Asset"
         [:map
          [:hash {:description "The SHA-256 of the file. Its address is `/api/v1/assets/{hash}`."} :string]
          [:filename :string]
          [:contentType {:description "What the bytes of the file show it to be."} :string]
          [:size :int]]))


(defn- at-most
  [field]
  [:string {:max (telemetry-limits/max-chars field)}])


(def telemetry-entry
  (into [:map
         [:level [:enum "warn" "error"]]
         [:message (at-most :message)]
         [:breadcrumbs {:optional true :description "What was logged before it."}
          [:vector {:max telemetry-limits/max-breadcrumbs} (at-most :breadcrumb)]]]
        (for [[wire-name field] {:stack      :stack
                                 :route      :route
                                 :appVersion :app-version
                                 :clientTime :client-time
                                 :userAgent  :user-agent
                                 :eventId    :event-id}]
          [wire-name {:optional true} [:maybe (at-most field)]])))


(def telemetry-body
  [:map [:entries [:vector {:min 1 :max telemetry-limits/max-entries} telemetry-entry]]])
