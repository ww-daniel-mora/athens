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


(def ^:private title (triples/iri :node/title))


(defn- names-now
  "What the pages that these names of things stand for are called now, by what they
  were called then. Only those that have another name.

  A page that is gone can have the name that another one has now. Then that other one
  keeps the name it had, so that two pages never become one."
  [log as-of names]
  (let [titles (fn [as-of] (into {} (map (juxt :s :o)) (facts log as-of names [:node/title])))
        now    (titles " ")]
    (loop [called (into {} (for [[page then] (titles as-of)] [then (now page then)]))]
      (let [taken (into #{} (comp (filter (fn [[_ n]] (< 1 n))) (map key)) (frequencies (vals called)))
            kept  (into {} (map (fn [[then now]] [then (if (taken now) then now)])) called)]
        ;; Keeping a name can take it from a third page.
        (if (= kept called)
          (into {} (remove (fn [[then now]] (= then now))) called)
          (recur kept))))))


(defn- with-names
  "The rows with these names for pages, in texts and as names of properties."
  [names rows]
  (cond->> rows
    (seq names) (map (fn [{:keys [p] :as row}]
                       (cond
                         (= title (str "<" p ">"))                      (update row :o #(names % %))
                         (= (triples/iri :block/string) (str "<" p ">")) (update row :o common-db/rename-all-mentions names)
                         :else                                          row)))))


(defn document
  "The page with this uid as it was after entry `seq` of the log, like
  `common-db/get-internal-representation`. Nil when it was not there. It has the name
  that it had, and calls other pages what they are called now, so that links and
  properties still lead to them."
  [log uid seq]
  (let [page  (triples/iri :block/uid uid)
        as-of (op-log/as-of log seq)
        named [:block/uid :node/title]]
    (when-some [own (when as-of (not-empty (facts log as-of [page] named)))]
      (let [blocks (into [] cat (iteration #(names-below log as-of %) :initk [page] :somef not-empty :kf identity))
            rows   (facts log as-of (cons page blocks) shown)
            ;; A property is shown by the title of the page that is its key.
            keys   (into #{} (comp (filter #(= (str (:p %)) "urn:athens:block/key")) (map #(str "<" (:o %) ">"))) rows)
            linked (into keys (map #(str "<" (:o %) ">")) (facts log as-of blocks [:block/refs]))
            rows   (with-names (names-now log as-of linked) (concat rows (facts log as-of keys named)))
            db     (d/db-with common-db/empty-db (triples/as-entities (concat own rows)))]
        (common-db/get-internal-representation db [:block/uid uid])))))
