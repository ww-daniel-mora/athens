(ns athens.types.board.shared
  "Generic (non-task-specific) helpers for the Board type - mirrors
  athens.types.query.shared but without any :task/status /
  :task/assignee-specific parsing, since Board's whole point is that it
  works for any entity type, not just Task."
  (:require
    [athens.types.query.shared :as query-shared]))


(def hidden-property-keys
  "Never worth showing as one of a card/row's own listed properties -
  either already shown elsewhere (title, the group-by column) or
  plumbing, not content."
  #{":block/uid" ":block/string" ":create/auth" ":create/time"
    ":last-edit/auth" ":last-edit/time" ":entity/type"})


(defn visible-properties
  [entity & [extra-hidden-key]]
  (->> (dissoc entity extra-hidden-key)
       (remove (fn [[k _v]] (contains? hidden-property-keys k)))
       (remove (fn [[_k v]] (clojure.string/blank? v)))))


(defn block-to-flat-map
  "Same shape as athens.types.query.shared/block-to-flat-map (flatten a
  block's own :block/string plus every property it has into one map,
  keyed by property name), minus that function's :task/status and
  :task/assignee-only rewrites - Board doesn't assume any particular
  property exists, so every property's raw :block/string value is kept
  as-is."
  [block]
  (let [{:block/keys [uid string properties create edits]} block
        create-auth-and-time    (query-shared/get-create-auth-and-time create)
        last-edit-auth-and-time (query-shared/get-last-edit-auth-and-time edits)
        props-map               (reduce-kv (fn [acc prop-key prop-val]
                                             (assoc acc prop-key (:block/string prop-val)))
                                           {}
                                           properties)]
    (merge {":block/uid"    uid
            ":block/string" string}
           props-map
           create-auth-and-time
           last-edit-auth-and-time)))
