(ns athens.self-hosted.triples
  "The graph as RDF triples: how a DataScript datom is written in Fluree.

  A thing is named after its identity in the graph, such as a block's uid, and a
  property after its attribute: `:block/string` is `<urn:athens:block/string>`."
  (:require
    [athens.common-db          :as common-db]
    [athens.self-hosted.fluree :as fluree]
    [clojure.string            :as string]
    [datascript.core           :as d])
  (:import
    (java.net
      URI
      URLDecoder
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


(defn iri
  "The name of the thing whose identity `attribute` is `v`, or of `attribute`."
  ([attribute]
   (str "<urn:athens:" (namespace attribute) "/" (name attribute) ">"))
  ([attribute v]
   (str "<urn:athens:" (namespace attribute) "/" (name attribute) "/"
        (URLEncoder/encode (str v) StandardCharsets/UTF_8) ">")))


(defn lasting
  "Triples about `thing` that mean nothing, one for each attribute that the history of a
  page is read from. They are to be in a ledger from its start on.

  Fluree 5.0.3 loses the past of an attribute that no thing has at the moment when it
  makes its index: `FROM <...@t:n>` then leaves out what had been there. So there is
  always one that has it."
  [thing]
  (for [[attribute value] {:block/uid         "\"\""
                           :node/title        "\"\""
                           :block/string      "\"\""
                           :block/open        "true"
                           :block/order       "\"\""
                           :block/children    thing
                           :block/key         thing
                           :block/property-of thing
                           :block/refs        thing}]
    (str thing " " (iri attribute) " " value)))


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


(defn of-row
  "The triple that Fluree answers with as a row, see `op-log/facts`."
  [{:keys [s p o]}]
  (string/join " " (map #(cond (instance? URI %) (str "<" % ">")
                               (string? %)       (fluree/literal %)
                               :else             (str %))
                        [s p o])))


(defn- lookup
  "The lookup ref of the thing with this name."
  [^URI name]
  (let [[kind attribute v] (string/split (subs (str name) (count "urn:athens:")) #"/" 3)
        v                  (URLDecoder/decode ^String v StandardCharsets/UTF_8)]
    [(keyword kind attribute) (cond-> v (= ["time" "ts"] [kind attribute]) parse-long)]))


(defn- attribute
  "The attribute of the property with this name."
  [^URI name]
  (apply keyword (string/split (subs (str name) (count "urn:athens:")) #"/")))


(defn graph
  "A graph with these rows of triples (`:s`, `:p`, `:o`)."
  [rows]
  (let [named? #(instance? URI %)
        things (into #{} (comp (mapcat (juxt :s :o)) (filter named?) (map lookup)) rows)]
    ;; The things come first, and all about one together: DataScript tells two properties
    ;; apart by their block and their key, and takes them for one while a part is missing.
    (-> common-db/empty-db
        (d/db-with (map #(into {} [%]) things))
        (d/db-with (for [[s rows]      (group-by :s rows)
                         {:keys [p o]} rows]
                     [:db/add (lookup s) (attribute p) (if (named? o) (lookup o) o)])))))


(defn- has?
  [db [e a v]]
  (boolean (seq (d/datoms db :eavt e a v))))


(def ^:private text
  "The attributes that make the text of a page. Which blocks are open is not part of it."
  #{:node/title :block/string :block/order :block/children :block/key :block/property-of})


(defn- page-uid
  "The uid of the page in whose text the entity `e` is, or nil."
  [db e]
  (let [path (cons e (common-db/get-parent-eids db e))
        top  (d/entity db (last path))]
    (when (and (:node/title top)
               (not-any? #(common-db/conversation (:node/title (:block/key (d/entity db %)))) path))
      (:block/uid top))))


(defn changes
  "The triples that are `:removed` and `:added` between two dbs, and the names of
  the `:pages` whose text they change. `tx-data` holds every datom
  that changed on the way, more than once if it did."
  [before after tx-data]
  (let [facts   (into [] (comp (remove (comp left-out :a)) (map (juxt :e :a :v)) (distinct)) tx-data)
        only    (fn [db other] (into [] (filter #(and (has? db %) (not (has? other %)))) facts))
        removed (only before after)
        added   (only after before)
        content (into #{} (comp (filter (comp text second)) (map first)) (concat removed added))]
    {:removed (mapv #(triple [before after] %) removed)
     :added   (mapv #(triple [after before] %) added)
     :pages   (into #{}
                    (comp (mapcat (fn [e] [(page-uid before e) (page-uid after e)]))
                          (remove nil?)
                          (map #(iri :block/uid %)))
                    content)}))


(defn all
  "Every triple of `db`."
  [db]
  (into [] (comp (remove (comp left-out :a)) (map #(triple [db] ((juxt :e :a :v) %)))) (d/datoms db :eavt)))
