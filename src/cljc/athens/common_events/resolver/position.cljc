(ns athens.common-events.resolver.position
  (:require
    [athens.common-db :as common-db]
    [athens.common-events.resolver.order :as order]
    [datascript.core :as d]))


(defn position-type
  [{:keys [relation]}]
  (cond (#{:last :first :before :after} relation) :child
        (:page/title relation)                    :property))


(defn- order-tx
  "Gives the block `uid` its key among the children of `parent-uid`."
  [db uid parent-uid {:keys [relation]} ref-uid]
  (let [eid   #(common-db/e-by-av db :block/uid %)
        ;; Not with `pull`: this is done for each block of a paste.
        items (into {} (for [{child :v} (d/datoms db :eavt (eid parent-uid) :block/children)]
                         [child (:v (first (d/datoms db :eavt child :block/order)))]))]
    ;; A new block has no eid yet.
    (for [[e k] (order/place items (or (eid uid) ::new) relation (some-> ref-uid eid))]
      (if (= ::new e)
        {:block/uid uid :block/order k}
        [:db/add e :block/order k]))))


(defn add-child
  [db uid position event-ref]
  (let [[ref-uid parent-uid] (common-db/position->uid+parent db position)]
    (cons {:block/uid      parent-uid
           :block/children [{:block/uid uid}]
           :block/edits    event-ref}
          (order-tx db uid parent-uid position ref-uid))))


(defn remove-child
  "Removes uid from parent-uid's children, and marks the parent edited. A block that is
  an orphan already has no parent-uid."
  [_db uid parent-uid event-ref]
  (cond->> [[:db/retract [:block/uid uid] :block/order]]
    parent-uid (into [[:db/retract [:block/uid parent-uid] :block/children [:block/uid uid]]
                      {:block/uid   parent-uid
                       :block/edits event-ref}])))


(defn move-child-within
  [db parent-uid uid position event-ref]
  (let [[ref-uid] (common-db/position->uid+parent db position)]
    (cons {:block/uid   parent-uid
           :block/edits event-ref}
          (order-tx db uid parent-uid position ref-uid))))


(defn add-property
  "Add uid as property under position. Transaction will fail if a property for position already exists."
  [db uid position event-ref]
  (let [title          (->> position :relation :page/title)
        [_ parent-uid] (common-db/position->uid+parent db position)
        add-child      {:block/uid         uid
                        :block/key         [:node/title title]
                        :block/property-of {:block/uid parent-uid
                                            :block/edits event-ref}}]
    [add-child]))


(defn remove-property
  [_db uid parent-uid event-ref]
  (let [remove-key   [[:db/retract [:block/uid uid] :block/key]
                      [:db/retract [:block/uid uid] :block/property-of]]
        update-edits [{:block/uid uid
                       :block/edits event-ref}
                      {:block/uid parent-uid
                       :block/edits event-ref}]]
    (concat remove-key update-edits)))
