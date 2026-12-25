(ns athens.self-hosted.web.datascript
  (:require
    [athens.common-db                      :as common-db]
    [athens.common-events                  :as common-events]
    [athens.common-events.graph.ops        :as graph-ops]
    [athens.common-events.resolver.atomic  :as atomic-resolver]
    [athens.common-events.schema           :as schema]
    [athens.common.logging                 :as log]
    [athens.self-hosted.auth               :as auth]
    [athens.self-hosted.clients            :as clients]
    [athens.self-hosted.components.metrics :as metrics]
    [athens.self-hosted.event-log          :as event-log]
    [athens.self-hosted.tracing            :as tracing]
    [athens.self-hosted.web.persistence    :as persistence]
    [datascript.core                       :as d])
  (:import
    (clojure.lang
      ExceptionInfo)))


(def supported-atomic-ops
  #{:block/new
    :block/save
    :block/open
    :block/remove
    :block/move
    :page/new
    :page/rename
    :page/merge
    :page/remove
    :shortcut/new
    :shortcut/remove
    :shortcut/move
    :composite/consequence})


;; We use a lock to ensure the order of event log writes and database transacts matches
;; and occurs in order.
(def single-writer-guard (Object.))


(defn- comment-block?
  [db block-eid]
  (= "[[athens/comment]]" (common-db/get-entity-type db block-eid)))


(defn- comment-author-uid
  [db block-eid]
  (-> (d/entity db block-eid)
      :block/create
      :event/user))


(defn- comment-authorized?
  [db {:op/keys [type args]} sender-uid]
  (let [target-uid (:block/uid args)]
    (or (not (#{:block/save :block/remove} type))
        (not target-uid)
        (let [eid [:block/uid target-uid]]
          (or (not (d/entity db eid))
              (not (comment-block? db eid))
              (let [author-uid (comment-author-uid db eid)]
                (or (nil? author-uid) (= author-uid sender-uid))))))))


(defn- op-creating
  "The :block/new op (if any, in the flattened atomic-ops list) that
  creates target-uid."
  [atomic-ops target-uid]
  (first (filter (fn [{:op/keys [type args]}]
                   (and (= :block/new type)
                        (= target-uid (:block/uid args))))
                 atomic-ops)))


(defn- key+parent-ref
  "[key parent-ref] for a block reference (a lookup ref, [:block/uid _] or
  [:node/title _]), whether it already exists in db (walked via
  common-db/get-parent-eid + property-key) or is only about to be
  created by a sibling :block/new op in the SAME flattened atomic-ops
  list. The latter matters because authorized? runs before the op is
  transacted: a reaction's freshly-created property-path segments (the
  first reaction on a block, or the first use of a given emoji on it)
  don't exist in db yet at check time - graph-ops/build-path
  (ops.cljc) emits one :block/new per missing path segment, and each one
  already carries both the segment's own key and a ref to its parent, as
  :block/position ({:relation {:page/title <key>}, :block/uid|:page/title
  <parent-ref>} - see ops.cljc's new-prop), so no db lookup is needed for
  those - just reading the sibling op already in this event."
  [db atomic-ops ref]
  (if (common-db/block-exists? db ref)
    [(common-db/property-key db ref) (common-db/get-parent-eid db ref)]
    (when (= :block/uid (first ref))
      (when-let [{:op/keys [args]} (op-creating atomic-ops (second ref))]
        (let [position (:block/position args)]
          [(get-in position [:relation :page/title])
           (cond
             (:block/uid position)  [:block/uid (:block/uid position)]
             (:page/title position) [:node/title (:page/title position)])])))))


(defn- ancestor-keys
  "Walks up to n levels from target-uid, collecting each level's own
  property key - [own-key parent-key grandparent-key ...] - stopping
  early (with a shorter result) if resolution fails at some level, e.g.
  because a level isn't a property node at all (an ordinary block/page
  has no :block/key of its own)."
  [db atomic-ops target-uid n]
  (loop [ref [:block/uid target-uid], n n, acc []]
    (if (or (zero? n) (nil? ref))
      acc
      (let [[k parent-ref] (key+parent-ref db atomic-ops ref)]
        (if k
          (recur parent-ref (dec n) (conj acc k))
          acc)))))


(defn- reaction-descendant-claims
  "For an EXISTING reaction emoji-node or the whole :reactions container,
  collects every descendant leaf's claimed user-id, recursing through any
  number of intermediate emoji-node levels."
  [db ref]
  (mapcat (fn [child]
            (let [child-eid (:db/id child)]
              (if (seq (:block/_property-of child))
                (reaction-descendant-claims db child-eid)
                [(common-db/property-key db child-eid)])))
          (:block/_property-of (d/entity db ref))))


(defn- reaction-authorized?
  "Rejects a :block/save or :block/remove targeting a reaction whose
  claimed user-id (path shape [\":reactions\" emoji user-id], recognized
  by property key regardless of whether the target already exists in db
  or is only about to be created in this same event - see
  key+parent-ref) doesn't match the sender's own uid - the reactions
  analogue of comment-authorized?, closing the gap documented at length
  in reactions.cljs's toggle-reaction docstring (now stale - superseded
  by this check). Symmetric across both directions per the plan's
  'obviously wrong' framing: adding a reaction that claims to be someone
  else's is exactly as forbidden as removing someone else's.

  Removing a whole emoji-node or the entire :reactions container at once
  (rather than a single leaf) is allowed only when EVERY descendant
  leaf's claimed user-id is the sender's own - removing a shared node
  must not become a side-channel for deleting just one other person's
  reaction by removing the group it happens to sit in."
  [db atomic-ops {:op/keys [type args]} sender-uid]
  (let [target-uid (:block/uid args)]
    (or (not target-uid)
        (not (#{:block/save :block/remove} type))
        (let [[own-key parent-key grandparent-key] (ancestor-keys db atomic-ops target-uid 3)]
          (cond
            ;; target is a reaction leaf itself - own key is the claimed user-id.
            (= ":reactions" grandparent-key)
            (= sender-uid own-key)

            ;; target is a whole emoji-node being removed.
            (and (= :block/remove type) (= ":reactions" parent-key))
            (every? #{sender-uid} (reaction-descendant-claims db [:block/uid target-uid]))

            ;; target is the whole :reactions container being removed.
            (and (= :block/remove type) (= ":reactions" own-key))
            (every? #{sender-uid} (reaction-descendant-claims db [:block/uid target-uid]))

            :else true)))))


(defn- atomic-op-authorized?
  "The check for a single, already-flattened atomic op - see authorized?
  for the composite-aware entry point every write path actually calls.
  atomic-ops is the full flattened list this op came from - needed by
  reaction-authorized? to resolve a freshly-created reaction leaf's
  ancestry (see key+parent-ref)."
  [db atomic-ops op sender-uid]
  (and (comment-authorized? db op sender-uid)
       (reaction-authorized? db atomic-ops op sender-uid)))


(defn authorized?
  "A narrow, additive check, not a general per-block ACL system (see
  docs/AUTH_DESIGN.md's explicit non-goal on that): rejects a :block/save
  or :block/remove op that targets either (a) an *existing comment*
  block whose recorded author (:block/create's :event/user, see
  common_db.cljc's v5-schema) resolves to a different account than the
  sender, or (b) a reaction whose claimed user-id doesn't match the
  sender - see comment-authorized? and reaction-authorized?. Ops on
  anything else - ordinary content, a comment with no recorded author
  (content without attribution), a target that doesn't exist and isn't
  recognizable as a reaction being created - are always allowed. These
  are the only two self-referential authorization cases asked for.

  op is flattened via graph-ops/extract-atomics first, so this checks
  EVERY atomic op inside a :composite/consequence, not just a possible
  bare top-level one - a plain comment edit that happens to introduce a
  [[page link]] to a not-yet-existing page is composite-wrapped by
  graph-ops/build-block-save-op itself, and every reaction op is always
  composite-wrapped by :graph/update-in - both would otherwise slip past
  a top-level-only check entirely. Called from exec!, the one function
  every write path (WS and REST/admin/auth/OIDC alike) already funnels
  through, so this is enforced everywhere, not just on the WS path."
  [db op sender-uid]
  (let [atomic-ops (graph-ops/extract-atomics op)]
    (every? #(atomic-op-authorized? db atomic-ops % sender-uid) atomic-ops)))


(def ^:private op-type-min-role
  "Minimum roles for graph operations exposed through generic submission.
  Account, invitation, and credential operations do not exist in the graph
  vocabulary; their HTTP handlers call SecureStore domain transactions."
  {})


(defn- role-rank
  [role]
  (case role :admin 2 :member 1 0))


(defn op-type-role-authorized?
  "Flattens op (composite or atomic) via graph-ops/extract-atomics and
  confirms sender-role permits EVERY atomic op type inside it -
  all-or-nothing, the same composite semantics authorized? above already
  uses, for the same reason: a composite hiding one admin-only op inside
  an otherwise-ordinary-looking submission must not slip through."
  [op sender-role]
  (every? (fn [{:op/keys [type]}]
            (>= (role-rank sender-role)
                (role-rank (get op-type-min-role type :member))))
          (graph-ops/extract-atomics op)))


(defn exec!
  [{:keys [conn]} fluree config {:event/keys [id op user-uid] :as event}]
  (if-not (authorized? @conn op user-uid)
    (common-events/build-event-rejected id
                                        "Not authorized to modify this"
                                        {:auth-error :not-authorized})
    (locking single-writer-guard
      (let [start-ns  (System/nanoTime)
            ;; structural-diff needs the PRE-transaction db to compute
            ;; old-vs-new links - captured here, before conn moves on, or
            ;; every diff comes out empty (old-links and new-links would
            ;; both reflect the already-applied new state).
            pre-tx-db @conn
            ;; A composite op resolves and transacts one atomic at a time, so
            ;; it can fail halfway. Resolving on a private copy first means a
            ;; failing op reaches neither the log nor the shared graph, and
            ;; readers never see a composite partly applied.
            next-conn (d/conn-from-db pre-tx-db)]
        (try
          (tracing/with-span "resolve op" {:athens.op/type (str (:op/type op))}
            (atomic-resolver/resolve-transact! next-conn event))
          (when-not (-> config :config :in-memory?)
            (tracing/with-span "append to log" {}
              (event-log/add-event! fluree id event)))
          (d/reset-conn! conn @next-conn)
          (when-some [persist-base-path (-> config :config :datascript :persist-base-path)]
            (when (persistence/throttled-save! persist-base-path conn event)
              (log/info "Persisted DataScript db as of event id" id)))
          (metrics/inc! :athens/event-processed-total {:status "accepted"})
          (metrics/gauge-set! :athens/datascript-conn-datoms (count (:eavt @conn)))
          ;; Reuses the exact functions the old, now-deleted client-side
          ;; PostHog reporting code used for the same computation - the
          ;; signal moves server-side (derived from the actually-accepted
          ;; op, not a client's own guess at what it sent), it isn't
          ;; reinvented.
          (let [new-pages  (count (graph-ops/ops->new-page-titles op))
                new-blocks (count (graph-ops/ops->new-block-uids op))
                [_removed added] (graph-ops/structural-diff pre-tx-db op)]
            (when (pos? new-pages) (metrics/inc! :athens/pages-created-total nil new-pages))
            (when (pos? new-blocks) (metrics/inc! :athens/blocks-created-total nil new-blocks))
            (when (pos? (count added)) (metrics/inc! :athens/refs-created-total nil (count added))))
          (common-events/build-event-accepted id)
          (catch ExceptionInfo ex
            (let [err-msg   (ex-message ex)
                  err-data  (ex-data ex)
                  err-cause (ex-cause ex)]
              (log/error ex (str "Exec event-id: " id
                                 " FAIL: " (pr-str {:msg   err-msg
                                                    :data  err-data
                                                    :cause err-cause})))
              (metrics/inc! :athens/event-processed-total {:status "rejected"})
              (common-events/build-event-rejected id err-msg err-data)))
          (finally
            (metrics/observe! :athens/event-processing-duration-seconds
                              (/ (- (System/nanoTime) start-ns) 1e9))))))))


(defn atomic-op-handler
  "Stamps the connection's own server-resolved :user/uid onto the event
  before exec! - never the client's, and never anything client-supplied.
  Resolves identity fresh, via auth/active-session-user against the live
  db, on every single op - not from clients/get-client-session's cached
  :user/uid, which is a mutable, freely client-rewritable (see
  presence.clj's update-handler) in-memory session used for display/
  broadcast purposes only, no longer trusted for identity at all. A
  revoked-mid-session account loses write access on its very next op,
  rather than whenever its session happens to expire. This should be
  unreachable in practice - hello already requires an active account
  before a connection is ever registered - but every write path still
  re-checks live rather than assuming that holds.

  authorized? is NOT checked here - exec! checks it for every write path
  (this one and REST/admin/auth/OIDC alike), so it isn't duplicated here."
  [datascript fluree config secure-store channel http-session {:event/keys [id op] :as event}]
  (let [username           (:username (clients/get-client-session channel))
        {:op/keys [type]}  op
        session-user       (auth/active-session-user secure-store http-session)
        uid                (:user/uid session-user)
        event              (common-events/add-user-uid event uid)]
    (log/debug "username:" username
               "event-id:" id
               "-> Received Atomic Op Type:" (pr-str type))
    (cond
      (nil? session-user)
      (common-events/build-event-rejected id
                                          "Not authenticated"
                                          {:auth-error :not-authenticated})

      (not (contains? supported-atomic-ops type))
      (common-events/build-event-rejected id
                                          (str "Under development event: " type)
                                          {:unsuported-type type})

      :else
      (exec! datascript fluree config event))))


(defn process-event!
  "Validates, execs, and (on success) broadcasts a server-constructed
  event to all connected clients - the shared path for every non-WS
  event source (admin routes, auth/invite completion, OIDC login).
  web.auth needs this function for invite-completion/login; graph-api's
  submit-op! (the /api/v1/ops write path) intentionally does NOT call
  this - see its own docstring for why it replicates these same two
  responsibilities (schema-validate, broadcast-on-success) directly
  around exec! instead."
  [datascript fluree config evt]
  (when-not (schema/valid-event? evt)
    (throw (ex-info "Invalid event" {:event   evt
                                     :explain (schema/explain-event evt)})))
  (when (->> evt
             (exec! datascript fluree config)
             :event/status
             (= :accepted))
    (clients/broadcast! evt)
    evt))
