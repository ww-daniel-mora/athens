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


(def event-type-graph-server
  [:enum
   :datascript/db-dump])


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
                 event-type-atomic]]
   [:event/create-time {:optional true} int?]
   [:event/presence-id {:optional true} string?]
   ;; Optional here for the same reason :event/presence-id is: this schema
   ;; validates the event as received over the wire, before the server has
   ;; stamped the sender's real identity onto it (see
   ;; web.datascript/atomic-op-handler and graph-api/submit-op!) - a client
   ;; never sets this itself. In practice it's always present on a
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
                 event-type-users-server
                 event-type-atomic]]])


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
     [:position {:optional true} position]]]])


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


(def logged-atomic
  "As the server sends it: with its place in the op log."
  (mu/assoc graph-ops-atomic :event/seq pos-int?))


(def event
  [:multi {:dispatch :event/type}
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


(defn explain-event-response
  [data]
  (-> event-response
      (m/explain data)
      (me/humanize)))


(def datom
  [:vector any?])


(def db-dump
  [:map
   [:event/args
    (mu/merge
      position
      [:map
       [:datoms
        ;; NOTE: this is because after serialization & deserialization data is represented differently
        [:sequential datom]]])]])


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
   (dispatch :datascript/db-dump db-dump true)
   ;; server specific presence events
   (dispatch :presence/session-id presence-session-id true)
   (dispatch :presence/online presence-online true)
   (dispatch :presence/all-online presence-all-online true)
   (dispatch :presence/offline presence-offline true)
   (dispatch :presence/update presence-update true)
   ;; server specific users events
   (dispatch :users/directory-updated users-directory-updated true)

   ;; ⚛️ Atomic Graph Ops
   (dispatch :op/atomic logged-atomic true)])


(def valid-server-event?
  (m/validator server-event))


(defn explain-server-event
  [data]
  (-> server-event
      (m/explain data)
      (me/humanize)))
