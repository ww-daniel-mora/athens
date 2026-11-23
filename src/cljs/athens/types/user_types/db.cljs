(ns athens.types.user-types.db
  "Reading user-defined types (ADR-0008). A type is a page explicitly
  marked as one: it carries a :type/properties property whose ordered
  children are [[Property Key]] refs. Child order is the creation
  tab-through order; a child with :type/skip-creation \"true\" stays a
  slot on the block but is left out of the tab-through.

  A block is an instance of type T when its :entity/type is \"[[T]]\" and
  T is a type page. The schema is live: a block stores only its type and
  the values actually filled in; its slots are read from the type page."
  (:require
    [athens.common-db :as common-db]
    [athens.db        :as db]
    [athens.reactive  :as reactive]
    [clojure.string   :as str]
    [datascript.core  :as d]))


(def properties-key ":type/properties")
(def skip-creation-key ":type/skip-creation")
(def entity-type-key ":entity/type")


(defn type-title
  "\"Book\" from an :entity/type value of \"[[Book]]\"; nil for anything
  else, including Athens' own [[athens/...]] types."
  [entity-type]
  (when-let [[_ title] (some->> entity-type str/trim (re-matches #"^\[\[(.+)\]\]$"))]
    (when-not (str/starts-with? title "athens/")
      title)))


(defn entity-type-for
  [title]
  (str "[[" title "]]"))


(def ^:private type-page-query
  '[:find ?prop .
    :in $ ?title ?key
    :where
    [?page :node/title ?title]
    [?prop :block/property-of ?page]
    [?prop :block/key ?k]
    [?k :node/title ?key]])


(defn type-page?
  "Non-reactive."
  [db title]
  (boolean (and title (d/q type-page-query db title properties-key))))


(defn type-page-reactive?
  [title]
  (boolean (and title @(reactive/q type-page-query db/dsdb title properties-key))))


(defn typed-entity?
  "Is `entity-type` (an :entity/type value) an instance of a type page?
  Reactive - safe inside render, where renderer dispatch happens."
  [entity-type]
  (type-page-reactive? (type-title entity-type)))


(defn- property-entry
  [child]
  (when-let [key (some-> (:block/string child) str/trim (common-db/strip-markup "[[" "]]") not-empty)]
    {:key              key
     :uid              (:block/uid child)
     :skip-creation?   (= "true" (some-> child :block/properties (get skip-creation-key) :block/string str/trim))}))


(defn type-properties-reactive
  "[{:key :uid :skip-creation?}] in order, for type page `title`."
  [title]
  (->> (-> (reactive/get-reactive-node-document [:node/title title])
           :block/properties (get properties-key) :block/children)
       (keep property-entry)
       vec))


(defn type-properties
  "Non-reactive type-properties-reactive."
  [db title]
  (let [uid (-> (common-db/get-block-property-document db [:node/title title])
                (get properties-key) :block/uid)]
    (->> (when uid (:block/children (common-db/get-block-document db [:block/uid uid])))
         (keep property-entry)
         vec)))


(defn creation-keys
  [type-props]
  (into [] (comp (remove :skip-creation?) (map :key)) type-props))


(def ^:private all-types-query
  '[:find [?title ...]
    :in $ ?key
    :where
    [?k :node/title ?key]
    [?prop :block/key ?k]
    [?prop :block/property-of ?page]
    [?page :node/title ?title]])


(defn all-types
  "Every type page's title, sorted. Non-reactive (the slash menu runs
  outside render)."
  [db]
  (->> (d/q all-types-query db properties-key) sort vec))


(defn all-types-reactive
  []
  (->> @(reactive/q all-types-query db/dsdb properties-key) sort vec))
