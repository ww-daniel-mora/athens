(ns athens.types.property-ops
  "Building blocks for writing a block's properties inside one atomic
  event, shared by every \"convert this block into X\" handler. UI-free,
  so handler namespaces required by the editor can use it."
  (:require
    [athens.common-db               :as common-db]
    [athens.common-events.graph.ops :as graph-ops]
    [athens.common.utils            :as common.utils]))


(defn property-uid
  "Uid of `key` on `block-uid`, or a fresh uid if it doesn't exist yet."
  [db block-uid key]
  (or (-> (common-db/get-block-document db [:block/uid block-uid])
          :block/properties (get key) :block/uid)
      (common.utils/gen-block-uid)))


(defn save-property-ops
  "Ops that set `key` on `block-uid` to `value`, creating the property
  block at `prop-uid` if it doesn't exist."
  [db block-uid key prop-uid value]
  (cond-> []
    (not (common-db/block-exists? db [:block/uid prop-uid]))
    (conj (graph-ops/build-block-new-op
            db prop-uid {:block/uid block-uid :relation {:page/title key}}))
    true
    (conj (graph-ops/build-block-save-op db prop-uid value))))


(defn set-property-ops
  [db block-uid key value]
  (save-property-ops db block-uid key (property-uid db block-uid key) value))
