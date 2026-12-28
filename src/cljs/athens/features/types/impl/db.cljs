(ns ^:no-doc athens.features.types.impl.db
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
    [athens.features.graph.core :as graph]
    [athens.lib.links.core :as links]
    [clojure.string   :as str]))


(def properties-key ":type/properties")
(def skip-creation-key ":type/skip-creation")
(def entity-type-key ":entity/type")


(defn type-title
  "\"Book\" from an :entity/type value of \"[[Book]]\"; nil for anything
  else, including Athens' own [[athens/...]] types."
  [entity-type]
  (when-let [title (some-> entity-type links/linked-title not-empty)]
    ;; A title is on one line.
    (when-not (or (re-find #"[\r\n]" title) (str/starts-with? title "athens/"))
      title)))


(defn type-page?
  "Non-reactive."
  [db title]
  (boolean (and title (common-db/has-property? db title properties-key))))


(defn type-page-reactive?
  [title]
  (graph/has-property? title properties-key))


(defn typed-entity?
  "Is `entity-type` (an :entity/type value) an instance of a type page?
  Reactive - safe inside render, where renderer dispatch happens."
  [entity-type]
  (type-page-reactive? (type-title entity-type)))


(defn- property-entry
  [child]
  (when-let [key (some-> (:block/string child) str/trim links/linked-title not-empty)]
    {:key              key
     :uid              (:block/uid child)
     :skip-creation?   (= "true" (some-> child :block/properties (get skip-creation-key) :block/string str/trim))}))


(defn type-properties-reactive
  "[{:key :uid :skip-creation?}] in order, for type page `title`."
  [title]
  (->> (-> (graph/page title)
           :block/properties (get properties-key) :block/children)
       (keep property-entry)
       vec))


(defn creation-keys
  [type-props]
  (into [] (comp (remove :skip-creation?) (map :key)) type-props))


(defn all-types
  "Returns the title of each type page, sorted."
  []
  (graph/titles-with properties-key))


(defn types-loading?
  "Checks whether some of `all-types` are on their way."
  []
  (graph/loading? :titles-with properties-key))


(defn when-types-here!
  "Calls `f` when `all-types` has all of them. Does not when there is no connection to get
  them. When they are here already, that is before this returns."
  [f]
  (graph/when-here! [[:titles-with properties-key]] f (constantly nil)))


(defn slots
  "See `athens.features.types.core/slots`."
  [entity-type]
  (let [title (type-title entity-type)]
    (if (and title (type-page-reactive? title))
      (into [entity-type-key]
            (map :key)
            (type-properties-reactive title))
      [])))
