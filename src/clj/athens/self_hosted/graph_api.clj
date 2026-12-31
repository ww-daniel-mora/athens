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
    [athens.features.meaning.core        :as meaning]
    [athens.features.page-finder.core    :as page-finder]
    [athens.lib.logging.core             :as log]
    [athens.self-hosted.find             :as find]
    [athens.self-hosted.history          :as history]
    [athens.self-hosted.items            :as items]
    [athens.self-hosted.links            :as links]
    [athens.self-hosted.near             :as near]
    [athens.self-hosted.op-log           :as op-log]
    [athens.self-hosted.web.assets       :as web.assets]
    [athens.self-hosted.web.datascript   :as web.datascript]
    [clojure.string                      :as string]
    [datascript.core                     :as d])
  (:import
    (clojure.lang
      ExceptionInfo)))


(defn- by-links
  "A place in a list that has the most links first, then goes by title."
  [link-count title]
  [(- link-count) title])


(defn page-by-links
  "The place of a page in a list of pages with `:links` as its `:order`."
  [{:page/keys [link-count title]}]
  (by-links link-count title))


(defprotocol GraphApi

  (submit-op!
    [this sender op]
    [this sender op id texts-read]
    "`id` is the id of the change: with the same id it is made only once. `texts-read` is
    that of `web.datascript/exec!`. sender is a resolved account map (at least :user/uid and :user/role -
    see athens.features.sign-in.core/caller and the Bearer-token
    equivalent). Rejects outright, before exec! ever runs, if sender's
    role doesn't permit op's type(s) - see
    web.datascript/op-type-role-authorized?. Returns exec!'s
    accepted/rejected result.")

  (read-page
    [this title]
    "The page titled `title`, see `items/page`, or nil.")

  (page-uid
    [this title]
    "The uid of the page that now has this title, or nil. It never changes.")

  (kind-of
    [this uid]
    "What has this uid: `:page`, `:block` or nil. A block that is on no page is not there.")

  (page-versions
    [this uid opts]
    "The changes to the page with this uid. See `history/versions`.")

  (read-page-version
    [this uid seq going-on?]
    "That page as it was after change `seq`, or nil when it was not there. `:page` has its
    uid, its title and `:page/child-count`. `(:blocks question after n)` gives its blocks,
    like `blocks-near`, for a `:depth` and an `:order`. See `history/page` for what they
    do not have. With `going-on?` the names of other pages in it can be those of when the
    reading of its parts began.")

  (read-block
    [this uid]
    "The block `uid`, see `items/block`, or nil.")

  (find-blocks
    [this filters after n]
    "Blocks from the whole graph. See `find/blocks`.")

  (finds-by-meaning?
    [this]
    "Whether this installation has the search by meaning.")

  (blocks-like
    [this text filters after n]
    "The blocks that mean something close to `text`. See `find/like`, and
    `athens.features.meaning.core/like` for what it throws.")

  (find-mentions
    [this text]
    "The pages that a text mentions without a link. See `page-finder/pages-in`. Only those
    that are sure when the search by meaning is off or does not answer.")

  (pages-named
    [this text]
    "The titles of the pages that a text names, in the order of the text. See
    `page-finder/pages-in`, for those that are sure.")

  (find-new-pages
    [this text names]
    "Those of `names` that could become pages. See `page-finder/new-pages-in`.")

  (blocks-near
    [this centres question filters after n]
    "Blocks around `centres`, different ones, each `[:node/title ..]` or `[:block/uid ..]`,
    that fit the filters of `find/blocks`. See `near/blocks` for the question. Each has its
    `:block/depth` and `:block/distance`, and its `:place` as a delay. Nil when one of the
    centres is not there.")

  (list-links
    [this filters after n]
    "Which pages link to which. See `links/links`.")

  (list-pages
    [this question after n]
    "Up to `n` pages in order of title, from the start or `after` a title. See
    `items/page`. With `:links` as `:order`, those with the most links to them come first,
    and `after` is a `page-by-links`. With a `:text`, only those that have it in the title, in upper or lower
    case. With the titles of pages as `:near`, only those pages and the ones at most
    `:distance` links away from one of them, 1 when left out, each with its
    `:page/distance`. Nil when one of these pages is not there.")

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


(defn- entities
  "The entity ids of these lookup refs, or nil when one of them is not there."
  [db refs]
  (let [found (map #(:db/id (d/entity db %)) refs)]
    (when (every? some? found)
      found)))


(defn- pages-titled
  "The entity ids of the pages with these titles, or nil when one of them is not there."
  [db titles]
  (entities db (map #(vector :node/title %) titles)))


(defn- around
  "See `blocks-near`, for centres with these entity ids."
  [db centres question filters after n]
  (let [question (cond-> question
                   (some some? (vals filters)) (assoc :fits? (set (find/matching db filters))))
        ;; The top of the first tree can be a block, deep in its page.
        page-of  (memoize (fn [top] (or (peek (common-db/get-parent-eids db top)) top)))]
    (mapv (fn [{:keys [e top depth distance] :as found}]
            (assoc (items/block db e (page-of top))
                   :block/depth    depth
                   :block/distance distance
                   ;; Only that of the last one is needed.
                   :place          (delay (near/place db found))))
          (near/blocks db centres question after n))))


(def ^:private versions-kept 8)


(defn- page-then
  "`history/page`, which takes long for a large page. A version calls other pages what they
  are called now, so it is made again after every edit. But someone who is `going-on?` in
  the parts of one gets the same one again."
  [kept log uid seq going-on?]
  (let [id       [(op-log/id log) uid seq]
        position (op-log/position log)]
    (or (some (fn [kept] (when (and (= id (:id kept)) (or going-on? (= position (:position kept)))) (:db kept))) @kept)
        (when-some [db (history/page log uid seq)]
          (swap! kept #(take versions-kept (cons {:id id :position position :db db} %)))
          db))))


(defrecord DatascriptGraphApi
  [datascript op-log asset-store meaning versions]

  GraphApi

  (submit-op!
    [this sender op]
    (submit-op! this sender op (utils/gen-event-id) nil))


  (submit-op!
    [_ sender op id texts-read]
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
          (web.datascript/exec! datascript op-log evt texts-read)))))


  (read-page
    [_ title]
    (let [db @(:conn datascript)]
      (some->> (d/entity db [:node/title title]) :db/id (items/page db))))


  (page-uid
    [_ title]
    (common-db/get-page-uid @(:conn datascript) title))


  (kind-of
    [_ uid]
    (let [db @(:conn datascript)]
      (when-some [{:keys [db/id node/title]} (d/entity db [:block/uid uid])]
        (cond
          title                 :page
          (items/block db id) :block))))


  (page-versions
    [_ uid opts]
    (history/versions (:connection op-log) uid opts))


  (read-page-version
    [_ uid seq going-on?]
    (when-some [db (page-then versions (:connection op-log) uid seq going-on?)]
      (let [e (:db/id (d/entity db [:block/uid uid]))]
        {:page   (select-keys (items/page db e) [:page/uid :page/title :page/child-count])
         :blocks #(around db [e] %1 {} %2 %3)})))


  (read-block
    [_ uid]
    (let [db @(:conn datascript)]
      (some->> (d/entity db [:block/uid uid]) :db/id (items/block db))))


  (find-blocks
    [_ filters after n]
    (find/blocks @(:conn datascript) filters after n))


  (finds-by-meaning?
    [_]
    (some? meaning))


  (blocks-like
    [_ text filters after n]
    (find/like @(:conn datascript) #(meaning/like meaning text %) filters after n))


  (find-mentions
    [_ text]
    (let [db @(:conn datascript)]
      (or (when meaning
            (try
              (page-finder/pages-in db text #(meaning/alike meaning %1 %2))
              (catch ExceptionInfo ex
                (let [{:keys [type status]} (ex-data ex)]
                  (when-not (#{"ai-service" "meaning"} (some-> type namespace))
                    (throw ex))
                  (log/warn "Cannot look for pages by meaning." type status)
                  nil))))
          (page-finder/pages-in db text nil))))


  (pages-named
    [_ text]
    (map :title (page-finder/pages-in @(:conn datascript) text nil)))


  (find-new-pages
    [_ text names]
    (page-finder/new-pages-in @(:conn datascript) text names))


  (blocks-near
    [_ centres question filters after n]
    (let [db @(:conn datascript)]
      (when-some [centres (entities db centres)]
        (around db centres question filters after n))))


  (list-links
    [_ {:keys [near] :as filters} after n]
    (let [db @(:conn datascript)]
      (when (or (nil? near) (pages-titled db near))
        (links/links db filters after n))))


  (list-pages
    [_ {:keys [text near distance order]} after n]
    (let [db      @(:conn datascript)
          text    (some-> text string/lower-case)
          centres (when near (pages-titled db near))
          away    (when centres
                    (into {} (for [[distance pages] (map-indexed vector (links/near db centres (or distance 1))), page pages]
                               [page distance])))]
      (when (or centres (nil? near))
        (let [fits (comp (filter #(or (nil? text) (string/includes? (string/lower-case (:v %)) text)))
                         (filter #(or (nil? near) (contains? away (:e %)))))
              page (fn [{:keys [e]}] (cond-> (items/page db e) near (assoc :page/distance (away e))))]
          (if (= :links order)
            (->> (d/datoms db :avet :node/title)
                 (into [] (comp fits (map (fn [{:keys [e v] :as datom}] [(by-links (items/link-count db e) v) datom]))))
                 (sort-by first)
                 (drop-while (fn [[place]] (and after (not (pos? (compare place after))))))
                 (take n)
                 (mapv (comp page peek)))
            (into []
                  (comp (remove #(= after (:v %))) fits (take n) (map page))
                  (d/index-range db :node/title (or after "") nil)))))))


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
           (mapv (fn [uid]
                   (let [{e :db/id title :node/title} (d/entity db [:block/uid uid])]
                     (if title (items/page db e) (items/block db e)))))))))


(defn new-graph-api
  "`meaning` is what `athens.features.meaning.core/follow!` gives, or nil."
  [datascript op-log asset-store meaning]
  (->DatascriptGraphApi datascript op-log asset-store meaning (atom ())))
