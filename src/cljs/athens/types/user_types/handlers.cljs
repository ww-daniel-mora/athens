(ns athens.types.user-types.handlers
  "Graph writes for user-defined types (ADR-0008): making a page a type,
  making a type from a block's properties, and turning a block into an
  instance of a type. UI-free, so the slash-command handler in
  textarea_keydown can require it."
  (:require
    [athens.common-db                     :as common-db]
    [athens.common-events                 :as common-events]
    [athens.common-events.bfs             :as bfs]
    [athens.common-events.graph.composite :as composite-ops]
    [athens.common-events.graph.ops       :as graph-ops]
    [athens.common.utils                  :as common.utils]
    [athens.db                            :as db]
    [athens.events.when-here              :as when-here]
    [athens.features.notifications.core   :as notifications]
    [athens.lib.links.core                :as links]
    [athens.types.property-ops            :as property-ops]
    [athens.types.user-types.db           :as types-db]
    [clojure.string                       :as str]
    [re-frame.core                        :as rf]))


(defn- property-children-ops
  "Ops appending one [[key]] child per key under the :type/properties
  block `props-uid`, skipping keys already listed."
  [db props-uid keys]
  (let [existing (->> (common-db/get-block-document db [:block/uid props-uid])
                      :block/children
                      (keep (fn [{:block/keys [string]}]
                              ;; Only a link with nothing around it.
                              (let [title (links/linked-title string)]
                                (when (= string (links/page-link title))
                                  title))))
                      set)
        new-keys (remove existing (distinct keys))]
    (when (seq new-keys)
      (bfs/internal-representation->atomic-ops
        db
        (mapv (fn [k] {:block/string (links/page-link k) :block/uid (common.utils/gen-block-uid)}) new-keys)
        {:block/uid props-uid :relation :last}))))


(defn- type-properties-path-ops
  "Ops creating `title`'s :type/properties block if needed, plus children
  for `keys`. Returns nil when there's nothing to write."
  [db title keys]
  (let [[props-uid path-ops] (graph-ops/build-path db [:node/title title] [types-db/properties-key])
        child-ops            (when (common-db/block-exists? db [:block/uid props-uid])
                               (property-children-ops db props-uid keys))
        ;; A brand-new :type/properties block doesn't exist in `db` yet, so
        ;; its children are built without an existing-children check.
        fresh-ops            (when-not (common-db/block-exists? db [:block/uid props-uid])
                               (when (seq keys)
                                 (bfs/internal-representation->atomic-ops
                                   db
                                   (mapv (fn [k] {:block/string (links/page-link k) :block/uid (common.utils/gen-block-uid)})
                                         (distinct keys))
                                   {:block/uid props-uid :relation :last})))]
    (cond-> (vec path-ops)
      ;; An empty :type/properties block still needs a write to exist.
      (and (seq path-ops) (empty? keys)) (conj (graph-ops/build-block-save-op db props-uid ""))
      (seq child-ops)                    (into child-ops)
      (seq fresh-ops)                    (into fresh-ops))))


(defn- transact!
  [op-type ops]
  (when (seq ops)
    (rf/dispatch-sync [:resolve-transact-forward
                       (->> ops
                            (composite-ops/make-consequence-op {:op/type op-type})
                            common-events/build-atomic-event)])))


(defn make-page-a-type!
  "Marks page `title` as a type (with no properties yet)."
  [title]
  (when-here/do! [[:page title]]
                 #(let [db @db/dsdb]
                    (when-not (types-db/type-page? db title)
                      (transact! :type/make-page-a-type (type-properties-path-ops db title []))))))


(defn add-type-property!
  [title key]
  (let [key (str/trim key)]
    (when (seq key)
      (when-here/do! [[:page title]]
                     #(transact! :type/add-property (type-properties-path-ops @db/dsdb title [key]))))))


(defn remove-type-property!
  [entry-uid]
  (let [db @db/dsdb]
    (transact! :type/remove-property [(graph-ops/build-block-remove-op db entry-uid)])))


(defn set-skip-creation!
  "Whether the tab-through skips this type property (it stays a slot)."
  [entry-uid skip?]
  (let [db @db/dsdb]
    (transact! :type/skip-creation
               (if skip?
                 (property-ops/set-property-ops db entry-uid types-db/skip-creation-key "true")
                 (when-let [uid (-> (common-db/get-block-document db [:block/uid entry-uid])
                                    :block/properties (get types-db/skip-creation-key) :block/uid)]
                   [(graph-ops/build-block-remove-op db uid)])))))


(defn unmake-type!
  "The page stops being a type. Blocks that used it keep their values as
  ordinary properties."
  [title]
  (let [db  @db/dsdb
        uid (-> (common-db/get-block-property-document db [:node/title title])
                (get types-db/properties-key) :block/uid)]
    (when uid
      (transact! :type/unmake [(graph-ops/build-block-remove-op db uid)]))))


(defn type-candidate-keys
  "Keys of a block's `properties` map that could define a type - not
  :entity/type and not internal plumbing (notifications, comments,
  reactions)."
  [properties]
  (->> (keys properties)
       (remove #{types-db/entity-type-key})
       (remove notifications/internal-property?)
       (remove #(str/starts-with? % "athens/"))
       sort
       vec))


(defn block-property-keys
  [db block-uid]
  (type-candidate-keys (:block/properties (common-db/get-block-document db [:block/uid block-uid]))))


(defn convert-block-to-type-event
  "The atomic event making `block-uid` an instance of type `title`,
  keeping its own text as the title. `string` is the block's intended
  text (e.g. with the /Type trigger removed) and is saved in the same
  event - switching renderer remounts the editor, so an unsaved draft
  would otherwise be lost."
  [db block-uid title string]
  ;; The save is unconditional: a save queued just before this one (the
  ;; editor's blur) may not have reached `db` yet, so comparing against
  ;; `db` can wrongly conclude there's nothing to write.
  (let [ops (cond-> (property-ops/set-property-ops db block-uid types-db/entity-type-key
                                                   (links/page-link title))
              (some? string) (conj (graph-ops/build-block-save-op db block-uid string)))]
    (->> ops
         (composite-ops/make-consequence-op {:op/type :type/convert-block})
         common-events/build-atomic-event)))


(defn convert-block-to-type!
  "Applies convert-block-to-type-event synchronously - an input-mode
  transition, so the next keystroke cannot land in the obsolete editor."
  [block-uid title string]
  (rf/dispatch-sync [:resolve-transact-forward
                     (convert-block-to-type-event @db/dsdb block-uid title string)]))


(defn make-type-from-block!
  "Creates (or extends) type page `title` from `block-uid`'s property keys
  and makes the block its first instance, in one atomic event."
  [block-uid title]
  (let [title (str/trim title)]
    (when (seq title)
      (when-here/do! [[:page title] [:block block-uid]]
                     #(let [db   @db/dsdb
                            keys (block-property-keys db block-uid)]
                        (transact! :type/make-from-block
                                   (into (type-properties-path-ops db title keys)
                                         (property-ops/set-property-ops db block-uid types-db/entity-type-key
                                                                        (links/page-link title)))))))))


(defn remove-type-from-block!
  "Removes `block-uid`'s :entity/type, leaving its values as ordinary
  properties."
  [block-uid]
  (let [db  @db/dsdb
        uid (-> (common-db/get-block-document db [:block/uid block-uid])
                :block/properties (get types-db/entity-type-key) :block/uid)]
    (when uid
      (transact! :type/remove-from-block [(graph-ops/build-block-remove-op db uid)]))))
