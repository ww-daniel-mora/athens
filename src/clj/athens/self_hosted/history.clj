(ns athens.self-hosted.history
  "How a page was: which entries of the log changed it, and what it held after
  any of them. Fluree answers both, so nothing is replayed."
  (:require
    [athens.common-db           :as common-db]
    [athens.self-hosted.fluree  :as fluree]
    [athens.self-hosted.op-log  :as op-log]
    [athens.self-hosted.time    :as time]
    [athens.self-hosted.triples :as triples]
    [clojure.string             :as string]
    [datascript.core            :as d]))


(defn versions
  "The changes to the page with this uid, newest first: which entry of the log each
  is, when it was made and by whom. `limit` at most, and only those `before` an entry
  if given."
  [log uid opts]
  (mapv (fn [{:keys [seq event]}]
          {:version/seq  seq
           :version/time (some-> (:event/create-time event) time/text)
           :version/user (:event/user-uid event)})
        (op-log/entries-about log (triples/iri :block/uid uid) opts)))


(def ^:private shown
  "The properties of a block that a document is made of."
  [:block/string :block/open :block/order :block/children :block/key :block/property-of])


(defn- values
  [variable names]
  (str "VALUES " variable " { " (string/join " " names) " } "))


(defn- names-below
  "The names of the blocks right below those with the names `parents`: their
  children and their properties."
  [log as-of parents]
  (into #{}
        (map #(str "<" (:s %) ">"))
        (concat (fluree/select log (str "SELECT ?s" as-of "{ " (values "?up" parents) "?up " (triples/iri :block/children) " ?s }"))
                (fluree/select log (str "SELECT ?s" as-of "{ " (values "?up" parents) "?s " (triples/iri :block/property-of) " ?up }")))))


(defn- facts
  "The triples of the things with these names, for some attributes. Asks for one
  attribute at a time: Fluree needs seconds for all the properties of a
  thousand things, and milliseconds for one property."
  [log as-of names attributes]
  (when (seq names)
    (for [attribute attributes
          row       (fluree/select log (str "SELECT ?s ?p ?o" as-of
                                            "{ " (values "?s" names) (values "?p" [(triples/iri attribute)])
                                            "?s " (triples/iri attribute) " ?o }"))]
      row)))


(defn document
  "The page with this uid as it was after entry `seq` of the log, like
  `common-db/get-internal-representation`. Nil when it was not there."
  [log uid seq]
  (let [page  (triples/iri :block/uid uid)
        as-of (op-log/as-of log seq)
        named [:block/uid :node/title]]
    (when-some [title (when as-of (not-empty (facts log as-of [page] named)))]
      (let [blocks (into [] cat (iteration #(names-below log as-of %) :initk [page] :somef not-empty :kf identity))
            rows   (facts log as-of (cons page blocks) shown)
            ;; A property is shown by the title of the page that is its key.
            keys   (into #{} (comp (filter #(= (str (:p %)) "urn:athens:block/key")) (map #(str "<" (:o %) ">"))) rows)
            db     (d/db-with common-db/empty-db (triples/as-entities (concat title rows (facts log as-of keys named))))]
        (common-db/get-internal-representation db [:block/uid uid])))))
