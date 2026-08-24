(ns athens.types.board.shared
  "Generic (non-task-specific) helpers for the Board type - mirrors
  athens.types.query.shared but without any :task/status /
  :task/assignee-specific parsing, since Board's whole point is that it
  works for any entity type, not just Task."
  (:require
    [athens.common-db :as common-db]
    [athens.db :as db]
    [athens.types.query.shared :as query-shared]))


(def hidden-property-keys
  "Never worth showing as one of a card/row's own listed properties -
  either already shown elsewhere (title, the group-by column) or
  plumbing, not content. :task/title is included alongside :block/string
  because a Task entity's real title lives in :task/title, not
  :block/string (which is blank for a real task) - the row/card title
  resolution already falls back to it (see table-el/kanban's title
  lookup), so it would otherwise show up a second time as an ordinary
  scrollable column."
  #{":block/uid" ":block/string" ":task/title" ":create/auth" ":create/time"
    ":last-edit/auth" ":last-edit/time" ":entity/type"})


(defn visible-properties
  [entity & [extra-hidden-key]]
  (->> (dissoc entity extra-hidden-key)
       (remove (fn [[k _v]] (contains? hidden-property-keys k)))
       (remove (fn [[_k v]] (clojure.string/blank? v)))))


(defn resolve-property-label
  "A raw property value can be a ((block-ref)) or a [[page-ref]], not
  plain text - Board can't assume any property has a curated
  string-only shape. Resolves either down to a plain display label: a
  block-ref becomes the referenced block's own :block/string, a
  page-ref becomes its bare title, anything else (already plain text)
  is returned as-is. For a label/heading context (a kanban column
  title, a card's \"key: value\" property line) - not rich, clickable
  content, see athens.parse-renderer/parse-and-render for that (used by
  table-el's cells). Deliberately not athens.parse-renderer/parse-to-
  text either - that function re-serializes a resolved ref back into
  \"((resolved title))\" text (its own :block-ref transform re-wraps the
  parens), which is correct for its own round-trip-to-markdown use
  cases but wrong for a plain label."
  [value]
  (when-not (clojure.string/blank? value)
    (cond
      (re-find #"^\(\((.+)\)\)$" value)
      (let [uid (query-shared/parse-for-uid value)]
        (or (common-db/get-block-string @db/dsdb uid) value))

      (re-find #"^\[\[(.+)\]\]$" value)
      (query-shared/parse-for-title value)

      :else value)))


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
