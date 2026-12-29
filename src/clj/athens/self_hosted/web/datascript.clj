(ns athens.self-hosted.web.datascript
  (:require
    [athens.common-db                      :as common-db]
    [athens.common-events                  :as common-events]
    [athens.common-events.graph.ops        :as graph-ops]
    [athens.common-events.resolver.atomic  :as atomic-resolver]
    [athens.lib.logging.core               :as log]
    [athens.self-hosted.auth               :as auth]
    [athens.self-hosted.changes            :as changes]
    [athens.self-hosted.clients            :as clients]
    [athens.self-hosted.components.metrics :as metrics]
    [athens.self-hosted.op-log             :as op-log]
    [athens.self-hosted.replay             :as replay]
    [athens.self-hosted.tracing            :as tracing]
    [athens.self-hosted.triples            :as triples]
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


(defn- comment-block?
  [db block-eid]
  (= "[[athens/comment]]" (common-db/get-entity-type db block-eid)))


(defn- comment-author-uid
  [db block-eid]
  (-> (d/entity db block-eid)
      :block/create
      :event/user))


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


(defn- property-path
  "Walks up from ref while it is a property. :keys are the property keys on the
  way, the lowest first, and :owner is the first block or page that is not a
  property itself. A property belongs to its owner: whoever may not change a
  comment may not change its type either."
  [db atomic-ops ref]
  (loop [ref ref, path [], seen #{}]
    (when (seen ref)
      (throw (ex-info "A block cannot be under itself" {:type :block-under-itself})))
    (let [[k parent-ref] (when ref (key+parent-ref db atomic-ops ref))]
      (if k
        (recur parent-ref (conj path k) (conj seen ref))
        {:keys path :owner ref}))))


(defn- position-path
  "The property-path that something put at `position` gets."
  [db atomic-ops {:keys [relation] :block/keys [uid] :page/keys [title]}]
  (let [ref    (if uid [:block/uid uid] [:node/title title])
        parent (property-path db atomic-ops ref)]
    (if-let [k (:page/title relation)]
      (update parent :keys #(into [k] %))
      parent)))


(defn- touched-paths
  "The property-paths that an op writes to: where its target is, and where it
  puts it."
  [db atomic-ops {:op/keys [type args]}]
  (let [{:block/keys [uid position]} args]
    (cond-> []
      (#{:block/save :block/remove :block/move} type)
      (conj (property-path db atomic-ops [:block/uid uid]))

      ;; An ordinary child does not change its parent.
      (and (#{:block/new :block/move} type)
           (map? (:relation position)))
      (conj (position-path db atomic-ops position)))))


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


(defn- comment-authorized?
  "Only its author may change a comment. Anyone may react to one: reactions are
  checked by reaction-authorized?."
  [db {:keys [keys owner]} sender-uid]
  (or (= ":reactions" (peek keys))
      (not (d/entity db owner))
      (not (comment-block? db owner))
      (let [author-uid (comment-author-uid db owner)]
        (or (nil? author-uid) (= author-uid sender-uid)))))


(defn- reaction-authorized?
  "Nobody may add, move or remove a reaction in someone else's name. A reaction
  is the property path [user-id emoji \":reactions\"], from the bottom up.

  Removing or moving a whole emoji, or all reactions, is allowed only when every
  reaction in it is the sender's own."
  [db {:op/keys [type args]} {path :keys} sender-uid]
  (let [own-group? #(every? #{sender-uid} (reaction-descendant-claims db [:block/uid (:block/uid args)]))
        depth      (when (= ":reactions" (peek path)) (count path))]
    (cond
      (nil? depth) true
      (<= 3 depth) (= sender-uid (nth path (- depth 3)))
      (and (#{:block/remove :block/move} type)
           (common-db/block-exists? db [:block/uid (:block/uid args)])) (own-group?)
      :else        true)))


(def ^:private system-pages
  "Pages whose title is part of how the checks here recognise a comment or a
  reaction. Renaming one would take the protection off all of them."
  #{"athens/comment" ":entity/type" ":reactions"})


(defn- atomic-op-authorized?
  "The check for a single, already-flattened atomic op - see authorized?
  for the composite-aware entry point every write path actually calls.
  atomic-ops is the full flattened list this op came from - needed to resolve
  the path of a block that this same event creates (see key+parent-ref)."
  [db atomic-ops {:op/keys [type args] :as op} sender-uid]
  (and (not (and (#{:page/rename :page/merge :page/remove} type)
                 (system-pages (:page/title args))))
       (every? (fn [path]
                 (and (comment-authorized? db path sender-uid)
                      (reaction-authorized? db op path sender-uid)))
               (touched-paths db atomic-ops op))))


(defn authorized?
  "A narrow, additive check, not a general per-block ACL system (see
  docs/AUTH_DESIGN.md's explicit non-goal on that): rejects an op that
  changes (a) an *existing comment*, including its properties, whose recorded
  author (:block/create's :event/user, see common_db.cljc's v5-schema) is a
  different account than the sender, (b) a reaction whose claimed user-id
  doesn't match the sender, or (c) the name of a page these checks rely on -
  see comment-authorized?, reaction-authorized? and system-pages. Ops on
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


(defn- log-failure
  "Neither the message nor the data of a failed op is logged in full: both can
  hold text from the graph, and logs are read outside its access control."
  [what id op ex]
  (log/error what "event-id:" id
             "op types:" (pr-str (mapv :op/type (graph-ops/extract-atomics op)))
             "error:" (.getName (class ex)) (pr-str (select-keys (ex-data ex) [:type :reason]))
             "at:" (str (first (.getStackTrace ^Throwable ex)))))


(defn- after-commit!
  "What follows once an event is in the log and in the graph. A failure here
  must not reach the sender as a rejection: the event did happen."
  [{:keys [conn place]} log pre-tx-db tx-data seq {:event/keys [id op] :as event}]
  (try
    (changes/publish! log {:id id :seq seq :before pre-tx-db :after @conn :tx-data tx-data})
    (when-some [store (:snapshots place)]
      (when (persistence/throttled-save! store (op-log/id log) conn event)
        (log/info "Persisted DataScript db as of event id" id)))
    (let [new-pages  (count (graph-ops/ops->new-page-titles op))
          new-blocks (count (graph-ops/ops->new-block-uids op))
          ;; Compares old links with new ones, so it needs the db from before.
          [_removed added] (graph-ops/structural-diff pre-tx-db op)]
      (when (pos? new-pages) (metrics/inc! :athens/pages-created-total nil new-pages))
      (when (pos? new-blocks) (metrics/inc! :athens/blocks-created-total nil new-blocks))
      (when (pos? (count added)) (metrics/inc! :athens/refs-created-total nil (count added))))
    (catch Exception ex
      (log-failure "Failed after applying" id op ex))))


(defn- follow-log!
  "Applies and broadcasts what is in the log and not in the graph: an event whose
  append got no answer."
  [{:keys [conn] :as datascript} log]
  (op-log/follow! log (fn [{:keys [seq event] :as entry}]
                        (let [before  @conn
                              tx-data (replay/apply-entry! conn entry)]
                          (after-commit! datascript log before tx-data seq event)))))


(defn- check-size
  "Throws when an event is larger than one that a client may send, wherever it is from."
  [event]
  (when-not (try
              (common-events/valid-serialized-event? (common-events/serialize event))
              ;; Transit goes 1000 levels deep.
              (catch RuntimeException _ false))
    (throw (ex-info "This change is too large" {:type :too-large}))))


(defn- check-texts
  "Throws when a block has another text than the one its sender read."
  [db texts-read]
  (doseq [[uid text] texts-read]
    (when-not (= text (:block/string (d/entity db [:block/uid uid]) ""))
      (throw (ex-info "The block has another text now." {:type :block-changed :block/uid uid})))))


(defn- commit!
  "Logs, applies and broadcasts an event. Returns its sequence number."
  [{:keys [conn] :as datascript} log {:event/keys [id op] :as event} texts-read]
  (check-size event)
  (check-texts @conn texts-read)
  (let [before               @conn
        ;; Resolved before it is logged, so an op that fails reaches neither the
        ;; log nor the shared graph.
        _                    (atomic-resolver/check-new-event before event)
        {:keys [db tx-data]} (tracing/with-span "resolve op" {:athens.op/type (str (:op/type op))}
                                                (atomic-resolver/apply-event before event))
        changes              (triples/changes before db tx-data)
        start-ns             (System/nanoTime)
        seq                  (tracing/with-span "append to log" {} (op-log/append! log id event changes))
        end-ns               (System/nanoTime)]
    ;; Nothing in between: the log is one ahead of the graph here.
    (d/reset-conn! conn db)
    (metrics/observe! :athens/op-log-append-duration-seconds (/ (- end-ns start-ns) 1e9))
    (after-commit! datascript log before tx-data seq event)
    seq))


(defn- answer
  "Brings the graph up to date with the log, and commits the event, unless the log
  has it or the sender may not."
  [{:keys [conn] :as datascript} log {:event/keys [id op user-uid] :as event} texts-read]
  (let [{logged :seq newest :last} (op-log/look-up log id)]
    (when (< (op-log/position log) newest)
      (follow-log! datascript log))
    (cond
      logged
      (common-events/build-event-accepted id logged)

      (not (authorized? @conn op user-uid))
      (common-events/build-event-rejected id "Not authorized to modify this" {:auth-error :not-authorized})

      :else
      (let [seq (commit! datascript log event texts-read)]
        (metrics/inc! :athens/event-processed-total {:status "accepted"})
        (common-events/build-event-accepted id seq)))))


(defn exec!
  "Checks, logs, applies and broadcasts one event as a single step, in the graph that
  `datascript` and `op-log` are the parts of. Its snapshots go where that graph keeps them. The lock
  covers all of it, so every client receives what the events changed in the order of
  the log. An event that is already in
  the log, sent again after a lost connection, is accepted and changes nothing.

  Throws `:fluree/unanswered` when Fluree does not answer for this log. The event may be saved,
  now or when it was sent before, so nobody may say that it was rejected. Sending
  it again, with the same id, is safe.

  `texts-read` has pairs of a block's uid and the text that the sender read there. When
  a block has another text by now, the event is rejected. The log does not keep them."
  [datascript {log :connection} {:event/keys [id op] :as event} & [texts-read]]
  (op-log/alone log (fn []
                      (let [start-ns (System/nanoTime)
                            reject   (fn [ex message data]
                                       (log-failure "Rejected" id op ex)
                                       (metrics/inc! :athens/event-processed-total {:status "rejected"})
                                       (common-events/build-event-rejected id message data))]
                        (try
                          (try
                            (answer datascript log event texts-read)
                            (catch ExceptionInfo ex
                              ;; Another server was first. The second time follows it.
                              (when-not (= :op-log/conflict (:type (ex-data ex)))
                                (throw ex))
                              (answer datascript log event texts-read)))
                          (catch ExceptionInfo ex
                            (case (:type (ex-data ex))
                              (:fluree/unanswered :op-log/conflict)
                              (do
                                ;; The message is one of ours, without text of the graph.
                                (log/error "Not known whether event-id:" id "is saved." (ex-message ex))
                                (metrics/inc! :athens/event-processed-total {:status "unanswered"})
                                (throw (ex-info (ex-message ex) {:type :fluree/unanswered} ex)))
                              (reject ex (ex-message ex) (ex-data ex))))
                          (catch Exception ex
                            ;; Unexpected, so its message was not written for anyone to read. The
                            ;; sender still needs an answer: without one it waits forever.
                            (reject ex "The server could not apply this change" {:type :internal-error}))
                          (finally
                            (metrics/observe! :athens/event-processing-duration-seconds
                                              (/ (- (System/nanoTime) start-ns) 1e9))))))))


(defn atomic-op-handler
  "Stamps the connection's own server-resolved :user/uid onto the event
  before exec! - never the client's, and never anything client-supplied.
  Resolves identity fresh, via auth/active-member against the live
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
  [datascript op-log secure-store channel http-session {:event/keys [id op] :as event}]
  (let [username           (:username (clients/get-client-session channel))
        {:op/keys [type]}  op
        session-user       (auth/active-member secure-store (:graph (:connection op-log)) http-session)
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

      ;; Every op, not just the outer one: a composite can hold any type.
      (not-every? supported-atomic-ops (cons type (map :op/type (graph-ops/extract-atomics op))))
      (common-events/build-event-rejected id
                                          (str "Under development event: " type)
                                          {:unsuported-type type})

      :else
      (exec! datascript op-log event))))
