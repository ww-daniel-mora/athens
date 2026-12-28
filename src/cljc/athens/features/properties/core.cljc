(ns athens.features.properties.core
  "Works out how to change the properties of a block or page.

  A property is a block that another block or page holds under a name. The
  name is the title of a page. Read properties with `athens.features.graph.core`.

  A change is a vector of graph operations. These functions return one and do
  not make it. To make it, the caller wraps it with
  `athens.common-events.graph.composite/make-consequence-op`, builds an event with
  `athens.common-events/build-atomic-event` and sends that. The browser event
  `:graph/transact` does all of this. A caller can join the changes of different
  properties into one, which is then one step to undo.

  `db` is the graph as it is now, a DataScript value. It must have the
  properties of the block. A browser can have only a part of the graph, so a
  caller there waits until `[:block uid]` is here."
  (:require
    [athens.common-db :as common-db]
    [athens.common-events.graph.ops :as graph-ops]
    [athens.common.utils :as common.utils]
    [datascript.core :as d]))


(defn- property-uid
  "Returns the uid of the property of `uid` with this name, or nil."
  [db uid property]
  (some (fn [block]
          (when (= property (get-in block [:block/key :node/title]))
            (:block/uid block)))
        (:block/_property-of (d/entity db [:block/uid uid]))))


(defn put
  "Returns the change that gives the block or page `uid` the property `property`
  with the text `value`.

  When it has no property with exactly this name, the change adds one. The change
  also makes each page that the name or a link in `value` needs and `db` does not
  have.

  An empty text is a value. A nil value gives an empty change, so `put` never
  removes a property: use `clear`. `db` must have `uid`, or making the change
  fails."
  [db uid property value]
  (if (nil? value)
    []
    (let [existing (property-uid db uid property)
          prop-uid (or existing (common.utils/gen-block-uid))
          title    (common-db/get-page-title db uid)
          owner    (if title {:page/title title} {:block/uid uid})]
      (cond-> []
        (not existing) (conj (graph-ops/build-block-new-op
                               db prop-uid (assoc owner :relation {:page/title property})))
        true           (conj (graph-ops/build-block-save-op db prop-uid value))))))


(defn clear
  "Returns the change that removes the property `property` of the block or page
  `uid`, with all that is under it. Returns an empty change when there is no such
  property, or no such block."
  [db uid property]
  (if-let [prop-uid (property-uid db uid property)]
    [(graph-ops/build-block-remove-op db prop-uid)]
    []))
