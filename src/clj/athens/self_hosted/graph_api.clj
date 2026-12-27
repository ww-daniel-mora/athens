(ns athens.self-hosted.graph-api
  "What the API does with the graph, without HTTP. `web.api-v1` has the routes.

  Every change goes through `web.datascript/exec!`, like those of the live connection,
  so both have the same checks and the same order. Accounts, invitations and tokens are
  in the SecureStore and are not here."
  (:require
    [athens.common-db                   :as common-db]
    [athens.common-events                :as common-events]
    [athens.common-events.graph.ops      :as graph-ops]
    [athens.common-events.schema         :as schema]
    [athens.common.utils                 :as utils]
    [athens.self-hosted.find             :as find]
    [athens.self-hosted.history          :as history]
    [athens.self-hosted.links            :as links]
    [athens.self-hosted.time             :as time]
    [athens.self-hosted.web.assets       :as web.assets]
    [athens.self-hosted.web.datascript   :as web.datascript]
    [datascript.core                     :as d]))


(defprotocol GraphApi

  (submit-op!
    [this sender op]
    [this sender op id]
    "`id` is the id of the change: with the same id it is made only once. sender is a resolved account map (at least :user/uid and :user/role -
    see athens.self-hosted.auth/active-session-user and the Bearer-token
    equivalent). Rejects outright, before exec! ever runs, if sender's
    role doesn't permit op's type(s) - see
    web.datascript/op-type-role-authorized?. Returns exec!'s
    accepted/rejected result.")

  (read-page
    [this title]
    "Internal-representation map for the page titled `title`, or nil.")

  (page-uid
    [this title]
    "The uid of the page that now has this title, or nil. It never changes.")

  (page-versions
    [this uid opts]
    "The changes to the page with this uid. See `history/versions`.")

  (read-page-version
    [this uid seq]
    "That page as it was after change `seq`, or nil. See `history/document`.")

  (read-block
    [this uid]
    "Internal-representation map for the block `uid`, or nil.")

  (find-blocks
    [this filters after n]
    "Blocks from the whole graph. See `find/blocks`.")

  (list-links
    [this filters after n]
    "Which pages link to which. See `links/links`.")

  (list-pages
    [this after n]
    "Up to `n` pages in order of title, from the start or `after` a title. Each has
    its `:page/uid`, `:page/title`, `:page/created-at`, `:page/edited-at` and
    `:page/link-count`.")

  (list-blocks-by-property
    [this prop-key prop-value after n]
    "Up to `n` of the blocks and pages that have this value for this property, in
    order of uid, from the start or `after` a uid."))


(defn- asset-create-blobs-exist?
  ":asset/create is reachable via this generic op-submission endpoint (any
  :member-role Bearer token, per op-type-min-role's default) - unlike the
  normal upload path (self-hosted.web.assets' own POST /api/assets
  handler), which always stores the blob to asset-store BEFORE building
  this op, so existence is guaranteed by construction there. This is the
  one path where that guarantee doesn't hold: a caller could submit a
  bare :asset/create op naming a hash nothing was ever uploaded for.
  Checked here, not in the shared .cljc resolver (which has no business
  depending on a JVM-only, potentially-networked AssetStore impl) and not
  in exec! (which every write path funnels through, most of which have
  nothing to do with assets) - this is the one call site that actually
  needs it."
  [asset-store op]
  (every? (fn [{:op/keys [type args]}]
            (or (not= type :asset/create)
                (and (web.assets/valid-hash? (:asset/hash args))
                     (web.assets/exists? asset-store (:asset/hash args)))))
          (graph-ops/extract-atomics op)))


(defn- page-summary
  [db title]
  (let [{:block/keys [uid create edits _refs]}
        (common-db/pull db [:block/uid :block/_refs
                            {:block/edits [{:event/time [:time/ts]}]}
                            {:block/create [{:event/time [:time/ts]}]}]
                        [:node/title title])
        ts (comp :time/ts :event/time)]
    #:page{:uid        uid
           :title      title
           :created-at (some-> (ts create) time/text)
           :edited-at  (some->> (seq (keep ts edits)) (apply max) time/text)
           :link-count (count _refs)}))


(defn- document
  "The page or block with all that is under it, a page with its uid too."
  [db eid]
  (some-> (common-db/get-internal-representation db eid)
          (assoc :block/uid (common-db/get-block-uid db eid))))


(defrecord DatascriptGraphApi
  [datascript op-log config asset-store]

  GraphApi

  (submit-op!
    [this sender op]
    (submit-op! this sender op (utils/gen-event-id)))


  (submit-op!
    [_ sender op id]
    (let [evt (-> op
                  common-events/build-atomic-event
                  (assoc :event/id id)
                  (common-events/add-user-uid (:user/uid sender)))]
      (cond
        (not (web.datascript/op-type-role-authorized? op (:user/role sender)))
        (common-events/build-event-rejected (:event/id evt)
                                            "Not authorized to submit this operation"
                                            {:auth-error :role-not-permitted})

        (not (asset-create-blobs-exist? asset-store op))
        (common-events/build-event-rejected (:event/id evt)
                                            "Referenced asset was never uploaded"
                                            {:validation-error :asset-not-found})

        :else
        (do
          (when-not (schema/valid-event? evt)
            (throw (ex-info "Invalid event" {:event   evt
                                             :explain (schema/explain-event evt)})))
          (web.datascript/exec! datascript op-log config evt)))))


  (read-page
    [_ title]
    (document @(:conn datascript) [:node/title title]))


  (page-uid
    [_ title]
    (common-db/get-page-uid @(:conn datascript) title))


  (page-versions
    [_ uid opts]
    (history/versions (:connection op-log) uid opts))


  (read-page-version
    [_ uid seq]
    (some-> (history/document (:connection op-log) uid seq)
            (assoc :block/uid uid)))


  (read-block
    [_ uid]
    (document @(:conn datascript) [:block/uid uid]))


  (find-blocks
    [_ filters after n]
    (find/blocks @(:conn datascript) filters after n))


  (list-links
    [_ filters after n]
    (links/links @(:conn datascript) filters after n))


  (list-pages
    [_ after n]
    (let [db @(:conn datascript)]
      (into []
            (comp (map :v) (remove #{after}) (take n) (map #(page-summary db %)))
            (d/index-range db :node/title (or after "") nil))))


  (list-blocks-by-property
    [_ prop-key prop-value after n]
    (let [db @(:conn datascript)]
      (->> (d/q '[:find [?uid ...]
                  :in $ ?prop-key ?prop-value
                  :where
                  [?prop-page :node/title ?prop-key]
                  [?prop-node :block/key ?prop-page]
                  [?prop-node :block/string ?prop-value]
                  [?prop-node :block/property-of ?parent]
                  [?parent :block/uid ?uid]]
                db prop-key prop-value)
           sort
           (drop-while #(and after (not (pos? (compare % after)))))
           (take n)
           (mapv #(document db [:block/uid %]))))))


(defn new-graph-api
  [datascript op-log config asset-store]
  (->DatascriptGraphApi datascript op-log config asset-store))
