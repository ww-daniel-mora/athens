(ns athens.types.query.run
  "Evaluating a query block: which entities it selects, which \"where\"
  conditions they must all meet (ADR-0008: \"and\" only), and their
  order. Shared by the query block itself and by pinned queries in the
  sidebar, so both always show the same rows.

  A query block stores its conditions as the children of its
  athens/query/where property, in order; each child carries
  athens/query/where/prop, .../op and .../value properties."
  (:require
    [athens.features.graph.core    :as graph]
    [athens.types.properties.kinds :as kinds]
    [athens.types.query.handlers   :as handlers]
    [athens.types.query.shared     :as shared]
    [clojure.string                :as str]
    [re-frame.core                 :as rf]))


(def where-key (str handlers/prefix "where"))
(def cond-prop-key (str handlers/prefix "where/prop"))
(def cond-op-key (str handlers/prefix "where/op"))
(def cond-value-key (str handlers/prefix "where/value"))
(def pinned-key (str handlers/prefix "pinned"))


(defn- prop-string
  [block key]
  (some-> block :block/properties (get key) :block/string str/trim not-empty))


(defn conditions
  "[{:uid :prop :op :value}] in order, from a query block document."
  [query-doc]
  (->> (-> query-doc :block/properties (get where-key) :block/children)
       (sort-by :block/order)
       (mapv (fn [c]
               {:uid   (:block/uid c)
                :prop  (prop-string c cond-prop-key)
                :op    (prop-string c cond-op-key)
                :value (or (some-> c :block/properties (get cond-value-key) :block/string) "")}))))


(defn spec
  "What a query block asks for, read from its document."
  [query-doc]
  {:select         (prop-string query-doc (str handlers/prefix "select"))
   :layout         (prop-string query-doc (str handlers/prefix "layout"))
   :sort-by        (prop-string query-doc (str handlers/prefix "sort/by"))
   :sort-direction (prop-string query-doc (str handlers/prefix "sort/direction"))
   :group-by       (prop-string query-doc (str handlers/prefix "group/by"))
   :conditions     (conditions query-doc)
   :pinned?        (= "true" (prop-string query-doc pinned-key))})


(defn complete?
  "A condition only filters once it names a property and an op, and has a
  value when its op takes one."
  [{:keys [prop op value]}]
  (and prop op
       (let [operand (kinds/operand-type (kinds/property-kind-reactive prop) op)]
         (or (nil? operand) (not (str/blank? value))))))


(defn- row-matcher
  "A predicate over flat rows for one complete condition. Reactive: reads
  the property's kind and choices."
  [{:keys [prop op value]} me]
  (let [kind    (kinds/property-kind-reactive prop)
        choices (when (= kind "choice") (kinds/choice-values-reactive prop))
        ctx     {:choices choices :me me}]
    (fn [row]
      (kinds/matches? kind op value (get row prop) ctx))))


(defn filter-rows
  [rows conds]
  (let [me       @(rf/subscribe [:auth/current-user-display-name])
        matchers (into [] (comp (filter complete?) (map #(row-matcher % me))) conds)]
    (if (seq matchers)
      (filterv (fn [row] (every? #(% row) matchers)) rows)
      (vec rows))))


(defn- sort-dir-fn
  [sort-direction]
  (if (= sort-direction "asc") compare (comp - compare)))


(defn sort-rows
  [rows sort-key sort-direction]
  (if sort-key
    (sort-by #(get % sort-key) (sort-dir-fn sort-direction) rows)
    rows))


(defn- unknown-property
  "A property of the conditions whose kind is not here yet, so nobody can tell what they
  match."
  [conditions]
  (some (fn [{:keys [prop]}] (when (and prop (kinds/loading? prop)) prop)) conditions))


(defn rows
  "Every matching entity as a flat row, filtered and sorted. Reactive."
  [{:keys [select conditions sort-by sort-direction]}]
  (when (and select (not (unknown-property conditions)))
    (-> (->> (graph/blocks-with ":entity/type" select)
             (map shared/block-to-flat-map))
        (filter-rows conditions)
        (sort-rows sort-by sort-direction))))


(defn on-its-way
  "What of the answer to `rows` is not here yet, as the arguments of `graph/loading?`, or
  nil. Reactive."
  [{:keys [select conditions]}]
  (when select
    (if-some [prop (unknown-property conditions)]
      [:page prop]
      (when (graph/loading? :blocks-with ":entity/type" select)
        [:blocks-with ":entity/type" select]))))
