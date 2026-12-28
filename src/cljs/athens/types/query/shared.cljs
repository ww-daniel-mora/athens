(ns athens.types.query.shared
  "Generic helpers for the query block. Nothing here assumes a particular
  entity type or property schema: rows are flat maps of a block's own
  string plus every property it has, keyed by property name."
  (:require
    [clojure.string                 :as string]
    [re-frame.core                  :as rf]))


(def hidden-property-keys
  "Never worth showing as one of a card/row's own listed properties -
  either already shown elsewhere (the title) or plumbing, not content."
  #{":block/uid" ":block/string" ":create/auth" ":create/time"
    ":last-edit/auth" ":last-edit/time" ":entity/type"})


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
    (rf/dispatch [:graph/put-property uid namespaced-key new-value])))


(defn visible-properties
  [entity & [extra-hidden-key]]
  (->> (dissoc entity extra-hidden-key)
       (remove (fn [[k _v]] (contains? hidden-property-keys k)))
       (remove (fn [[_k v]] (string/blank? v)))))
