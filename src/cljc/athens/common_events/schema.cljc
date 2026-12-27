(ns athens.common-events.schema
  (:require
    [athens.common-events.graph.schema :as graph-schema]
    [malli.core                        :as m]
    [malli.error                       :as me]
    [malli.util                        :as mu]))


(def event-type-presence-client
  [:enum
   :presence/hello
   :presence/update])


(def event-type-presence-server
  [:enum
   :presence/session-id
   :presence/online
   :presence/all-online
   :presence/offline
   :presence/update])


(def event-type-graph-client
  [:enum
   :graph/read])


(def event-type-graph-server
  [:enum
   :graph/loaded
   :graph/part
   :graph/changed])


(def event-type-users-server
  [:enum
   :users/directory-updated])


(def event-type-atomic
  [:enum
   :op/atomic])


(def event-common
  [:map
   [:event/id uuid?]
   [:event/type [:or
                 event-type-presence-client
                 event-type-graph-client
                 event-type-atomic]]
   [:event/create-time {:optional true} int?]
   [:event/presence-id {:optional true} string?]
   ;; Optional here for the same reason :event/presence-id is: this schema
   ;; validates the event as received over the wire, before the server has
   ;; stamped the sender's real identity onto it (see
   ;; web.datascript/atomic-op-handler and graph-api/submit-op!). What a client
   ;; says here is not used: ours says it for its own copy of the graph. In practice it's always present on a
   ;; persisted/transacted :op/atomic event once accounts became mandatory
   ;; (see docs/AUTH_DESIGN.md), just not enforceable at this validation
   ;; point without also splitting wire-schema from persisted-schema, which
   ;; is a bigger change than this one.
   [:event/user-uid {:optional true} string?]])


(def event-common-server
  [:map
   [:event/id uuid?]
   [:event/type [:or
                 event-type-graph-server
                 event-type-presence-server
                 event-type-users-server]]])


(defn dispatch
  ([type args]
   (dispatch type args false))
  ([type args server?]
   [type (mu/merge
           (if server?
             event-common-server
             event-common)
           args)]))


(def session-id
  [:session-id string?])


;; Having all keys optional enables us to have
;; anonymous or third party clients.
;; These are the keys our client uses, if present.
(def session-intro
  [:map
   [:username {:optional true} string?]
   [:color {:optional true} string?]
   [:block-uid {:optional true} string?]])


(def session
  (mu/merge
    session-intro
    [:map
     session-id]))


(def position
  "How far into which op log."
  [:map
   [:log-id string?]
   [:seq nat-int?]])


(def presence-hello
  [:map
   [:event/args
    [:map
     [:session-intro session-intro]
     ;; Old clients do not say it, and are refused with a reason.
     [:protocol {:optional true} pos-int?]
     [:position {:optional true} position]
     ;; For who asks for the blocks with `:graph/read`.
     [:pages-only? {:optional true} boolean?]]]])


(def presence-session-id
  [:map
   [:event/args
    [:map
     session-id]]])


(def presence-update
  [:map
   [:event/args
    session]])


(def presence-online
  [:map
   [:event/args
    session]])


(def presence-all-online
  [:map
   [:event/args
    [:vector
     session]]])


(def presence-offline
  presence-online)


(def graph-ops-atomic
  [:map
   [:event/op graph-schema/atomic-op]])


(def question
  "Which blocks a client asks for, see `athens.self-hosted.parts`. Closed: one that the
  server does not know would get blocks that nobody asked for."
  [:map {:closed true}
   [:uids {:optional true} [:sequential {:max 1000} string?]]
   [:near {:optional true} string?]
   [:distance {:optional true} [:int {:min 0 :max 5}]]
   [:depth {:optional true} nat-int?]
   [:order {:optional true} [:enum :reading :nearest]]
   [:text {:optional true} string?]
   [:links-to {:optional true} string?]
   [:links-to-block {:optional true} string?]
   [:property {:optional true} string?]
   [:value {:optional true} string?]
   [:mentions {:optional true} string?]
   [:edited-from {:optional true} int?]
   [:edited-before {:optional true} int?]])


(def graph-read
  [:map
   [:event/args
    [:map
     [:question question]
     [:limit [:int {:min 1 :max 1000}]]
     ;; What the answer before this one had as `:next`.
     [:after {:optional true} any?]]]])


(def event
  [:multi {:dispatch :event/type}
   (dispatch :graph/read graph-read)
   (dispatch :presence/hello presence-hello)
   (dispatch :presence/update presence-update)
   (dispatch :op/atomic graph-ops-atomic)])


(def valid-event?
  (m/validator event))


(defn explain-event
  [data]
  (-> event
      (m/explain data)
      (me/humanize)))


(def event-status
  [:enum :rejected :accepted])


(def event-response-common
  [:map
   [:event/id uuid?]
   [:event/status event-status]])


(def rejection-reason
  [:enum :introduce-yourself :stale-client])


(def response-rejected
  [:map
   [:reject/reason [:or string? rejection-reason]]
   [:reject/data {:optional true} map?]])


(def event-response
  [:multi {:dispatch :event/status}
   [:accepted (mu/assoc event-response-common [:event/seq {:optional true}] pos-int?)]
   [:rejected (mu/merge event-response-common
                        response-rejected)]])


(def valid-event-response?
  (m/validator event-response))


(def graph-loaded
  [:map
   [:event/args
    (mu/merge position [:map [:records [:sequential map?]]])]])


(def graph-part
  "`:next` is there when there is more: what to go on after."
  [:map
   [:event/args
    [:map
     [:seq nat-int?]
     [:records [:sequential map?]]
     [:next {:optional true} any?]]]])


(def graph-changed
  [:map
   [:event/args
    [:map
     [:seq pos-int?]
     [:put [:sequential map?]]
     [:remove [:sequential string?]]]]])


(def users-directory-updated
  [:map
   [:event/args
    [:map
     [:users
      [:vector
       [:map
        [:user/uid string?]
        [:user/display-name string?]]]]]]])


(def server-event
  [:multi {:dispatch :event/type}
   ;; server specific graph events
   (dispatch :graph/loaded graph-loaded true)
   (dispatch :graph/changed graph-changed true)
   (dispatch :graph/part graph-part true)
   ;; server specific presence events
   (dispatch :presence/session-id presence-session-id true)
   (dispatch :presence/online presence-online true)
   (dispatch :presence/all-online presence-all-online true)
   (dispatch :presence/offline presence-offline true)
   (dispatch :presence/update presence-update true)
   ;; server specific users events
   (dispatch :users/directory-updated users-directory-updated true)])


(def valid-server-event?
  (m/validator server-event))


(defn explain-server-event
  [data]
  (-> server-event
      (m/explain data)
      (me/humanize)))
