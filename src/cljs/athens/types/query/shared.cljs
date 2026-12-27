(ns athens.types.query.shared
  "Generic helpers for the query block. Nothing here assumes a particular
  entity type or property schema: rows are flat maps of a block's own
  string plus every property it has, keyed by property name."
  (:require
    [athens.common-events.graph.ops :as graph-ops]
    [athens.features.graph.core     :as graph]
    [athens.lib.links.core          :as links]
    [clojure.string                 :as string]
    [re-frame.core                  :as rf]))


(def hidden-property-keys
  "Never worth showing as one of a card/row's own listed properties -
  either already shown elsewhere (the title) or plumbing, not content."
  #{":block/uid" ":block/string" ":create/auth" ":create/time"
    ":last-edit/auth" ":last-edit/time" ":entity/type"})


(defn get-create-auth-and-time
  [create-event]
  {":create/auth" (get-in create-event [:event/auth :presence/id])
   ":create/time" (get-in create-event [:event/time :time/ts])})


(defn get-last-edit-auth-and-time
  [edit-events]
  (let [last-edit (last edit-events)]
    {":last-edit/auth" (get-in last-edit [:event/auth :presence/id])
     ":last-edit/time" (get-in last-edit [:event/time :time/ts])}))


(defn property-getter
  "Returns a `(fn [hm ks] ...)` that reads each of `ks` from `hm` under
  `prefix` (include the trailing slash, e.g. \"athens/query/\")."
  [prefix]
  (fn [hm ks]
    (->> (map #(str prefix %) ks)
         (map #(get hm %)))))


(defn update-namespaced-property
  [prefix uid key new-value]
  (let [namespaced-key (str prefix key)]
    (rf/dispatch [:graph/update-in [:block/uid uid] [namespaced-key]
                  (fn [db prop-uid]
                    [(graph-ops/build-block-save-op db prop-uid new-value)])])))


(defn visible-properties
  [entity & [extra-hidden-key]]
  (->> (dissoc entity extra-hidden-key)
       (remove (fn [[k _v]] (contains? hidden-property-keys k)))
       (remove (fn [[_k v]] (string/blank? v)))))


(defn resolve-property-label
  "A raw property value can be a ((block-ref)) or a [[page-ref]], not
  plain text - the query block can't assume any property has a curated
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
  (when-not (string/blank? value)
    (let [uid (links/linked-uid value)]
      (cond
        ;; Only a link with nothing around it, on one line.
        (re-find #"[\r\n]" value) value

        (and (seq uid) (= value (links/block-ref uid)))
        (or (:block/string (graph/heading uid)) value)

        ;; An empty link stays as it is.
        :else (or (not-empty (links/title-or-text value)) value)))))


(defn block-to-flat-map
  "Flattens a block's own :block/string plus every property it has into
  one map keyed by property name. Every property's raw :block/string
  value is kept as-is - no property is assumed to exist."
  [block]
  (let [{:block/keys [uid string properties create edits]} block
        create-auth-and-time    (get-create-auth-and-time create)
        last-edit-auth-and-time (get-last-edit-auth-and-time edits)
        props-map               (reduce-kv (fn [acc prop-key prop-val]
                                             (assoc acc prop-key (:block/string prop-val)))
                                           {}
                                           properties)]
    (merge {":block/uid"    uid
            ":block/string" string}
           props-map
           create-auth-and-time
           last-edit-auth-and-time)))
