(ns athens.self-hosted.triples
  "The graph as RDF triples: how a DataScript datom is written in Fluree.

  A thing is named after its identity in the graph, such as a block's uid, and a
  property after its attribute: `:block/string` is `<urn:athens:block/string>`."
  (:require
    [athens.self-hosted.fluree :as fluree]
    [clojure.string            :as string]
    [datascript.core           :as d])
  (:import
    (java.net
      URI
      URLEncoder)
    (java.nio.charset
      StandardCharsets)))


(def ^:private identities
  "What names a thing. A page has a uid and a title, and only the title changes."
  [:block/uid :event/uid :time/ts :asset/hash :presence/id])


(def ^:private left-out
  "`:block/property-of+key` is made of two others. The rest is about the
  DataScript schema."
  #{:block/property-of+key :migrations/version :schema/version})


(defn- iri
  "The name of the thing whose identity `attribute` is `v`, or of `attribute`."
  ([attribute]
   (str "<urn:athens:" (namespace attribute) "/" (name attribute) ">"))
  ([attribute v]
   (str "<urn:athens:" (namespace attribute) "/" (name attribute) "/"
        (URLEncoder/encode (str v) StandardCharsets/UTF_8) ">")))


(defn- entity-iri
  "The name of the entity `e`, which is in one of `dbs`."
  [dbs e]
  (or (first (for [db        dbs
                   attribute identities
                   datom     (d/datoms db :eavt e attribute)]
               (iri attribute (:v datom))))
      (throw (ex-info "An entity without an identity" {:type :triples/no-identity}))))


(defn- object
  [dbs a v]
  (cond
    (= :db.type/ref (get-in (d/schema (first dbs)) [a :db/valueType])) (entity-iri dbs v)
    (string? v)                                                        (fluree/literal v)
    (or (int? v) (boolean? v))                                         (str v)
    :else (throw (ex-info "A value that has no triple" {:type :triples/no-value :attribute a :class (class v)}))))


(defn- triple
  [dbs [e a v]]
  (str (entity-iri dbs e) " " (iri a) " " (object dbs a v)))


(defn in-ledger
  "Every triple of the graph that the ledger of `log` holds."
  [log]
  (let [write #(cond (instance? URI %) (str "<" % ">")
                     (string? %)       (fluree/literal %)
                     :else             (str %))]
    (into []
          (comp (map :p)
                (filter #(string/starts-with? (str %) "urn:athens:"))
                (mapcat (fn [p]
                          (map (fn [{:keys [s o]}] (string/join " " (map write [s p o])))
                               (fluree/select log (str "SELECT ?s ?o { ?s <" p "> ?o }"))))))
          (fluree/select log "SELECT DISTINCT ?p { ?s ?p ?o }"))))


(defn- has?
  [db [e a v]]
  (boolean (seq (d/datoms db :eavt e a v))))


(defn changes
  "The triples that are `:removed` and `:added` between two dbs. `tx-data` holds
  every datom that changed on the way, more than once if it did."
  [before after tx-data]
  (let [facts (into [] (comp (remove (comp left-out :a)) (map (juxt :e :a :v)) (distinct)) tx-data)
        only  (fn [db other] (into [] (filter #(and (has? db %) (not (has? other %)))) facts))]
    {:removed (mapv #(triple [before after] %) (only before after))
     :added   (mapv #(triple [after before] %) (only after before))}))


(defn all
  "Every triple of `db`."
  [db]
  (into [] (comp (remove (comp left-out :a)) (map #(triple [db] ((juxt :e :a :v) %)))) (d/datoms db :eavt)))
