(ns athens.self-hosted.graph-api
  "The GraphApi protocol - the one seam every client-facing API adapter
  (today: none yet; next: the /api/v1 reitit surface) is meant to depend
  on, instead of reaching into web.datascript/common-db/graph-ops
  directly. Not introduced for swappable-backend flexibility - there is
  exactly one implementation, DatascriptGraphApi, and no plan for a
  second - but for two things a bare-function API doesn't give you: a
  single, narrow, explicit contract an HTTP adapter can be written and
  tested against without a live conn, and a clear boundary between
  'public API surface' and 'internal implementation' so the two can
  evolve independently, the same way this session's exec!/authorized?
  work drew a boundary around write authorization rather than leaving it
  implicit in each call site.

  Every write funnels through submit-op! -> web.datascript/process-event!
  -> exec! -> authorized?, identical to every other write path in this
  codebase (WS, /api/admin/*, /auth/*) - no second write implementation
  exists to drift from the first."
  (:require
    [athens.common-db                   :as common-db]
    [athens.common-events                :as common-events]
    [athens.common-events.schema         :as schema]
    [athens.self-hosted.clients          :as clients]
    [athens.self-hosted.web.datascript   :as web.datascript]
    [datascript.core                     :as d]))


(defprotocol GraphApi
  (submit-op! [this sender op]
    "sender is a resolved account map (at least :user/uid and :user/role -
    see athens.self-hosted.auth/active-session-user and the Bearer-token
    equivalent). Rejects outright, before exec! ever runs, if sender's
    role doesn't permit op's type(s) - see
    web.datascript/op-type-role-authorized?. Returns exec!'s
    accepted/rejected result.")
  (read-page [this title]
    "Internal-representation map for the page titled `title`, or nil.")
  (read-block [this uid]
    "Internal-representation map for the block `uid`, or nil.")
  (list-pages [this]
    "Every page in the graph - see common-db/get-all-pages.")
  (list-blocks-by-property [this prop-key prop-value]
    "Internal-representation of every block/page carrying an own property
    keyed prop-key - matching prop-value exactly if given, or any value
    at all if prop-value is nil. The generic primitive comments (`prop-
    key` \":entity/type\", value \"[[athens/comment]]\"\") /
    reactions / tasks listing are all built from, rather than one
    bespoke query per resource type.")
  (changes-since [this cursor]
    "Not yet implemented - see CSRF/API plan's deferred change-feed
    design (needs a cursor over Fluree's durable event log)."))


(defrecord DatascriptGraphApi [datascript fluree config]
  GraphApi

  (submit-op! [_ sender op]
    ;; Deliberately doesn't call web.datascript/process-event! - that fn
    ;; returns the input evt on success or bare nil on rejection (fine
    ;; for its existing callers, which only ever check truthiness), but
    ;; submit-op! needs the actual {:event/status :accepted/:rejected ...}
    ;; result to hand back to an HTTP caller. Replicates process-event!'s
    ;; two responsibilities (schema-validate, broadcast on success)
    ;; directly around exec!, which already carries the full result.
    (let [evt (-> op
                  common-events/build-atomic-event
                  (common-events/add-user-uid (:user/uid sender)))]
      (if-not (web.datascript/op-type-role-authorized? op (:user/role sender))
        (common-events/build-event-rejected (:event/id evt)
                                            "Not authorized to submit this operation"
                                            {:auth-error :role-not-permitted})
        (do
          (when-not (schema/valid-event? evt)
            (throw (ex-info "Invalid event" {:event   evt
                                             :explain (schema/explain-event evt)})))
          (let [result (web.datascript/exec! datascript fluree config evt)]
            (when (= :accepted (:event/status result))
              (clients/broadcast! evt))
            result)))))

  (read-page [_ title]
    (common-db/get-internal-representation @(:conn datascript) [:node/title title]))

  (read-block [_ uid]
    (common-db/get-internal-representation @(:conn datascript) [:block/uid uid]))

  (list-pages [_]
    (common-db/get-all-pages @(:conn datascript)))

  (list-blocks-by-property [_ prop-key prop-value]
    (let [db      @(:conn datascript)
          matches (if (some? prop-value)
                    (d/q '[:find [?parent ...]
                           :in $ ?prop-key ?prop-value
                           :where
                           [?prop-page :node/title ?prop-key]
                           [?prop-node :block/key ?prop-page]
                           [?prop-node :block/string ?prop-value]
                           [?prop-node :block/property-of ?parent]]
                         db prop-key prop-value)
                    (d/q '[:find [?parent ...]
                           :in $ ?prop-key
                           :where
                           [?prop-page :node/title ?prop-key]
                           [?prop-node :block/key ?prop-page]
                           [?prop-node :block/property-of ?parent]]
                         db prop-key))]
      (into [] (map #(common-db/get-internal-representation db %)) matches)))

  (changes-since [_ _cursor]
    (throw (ex-info "changes-since is not yet implemented - needs a cursor over Fluree's durable event log, see the API plan's deferred section" {}))))


(defn new-graph-api
  [datascript fluree config]
  (->DatascriptGraphApi datascript fluree config))
