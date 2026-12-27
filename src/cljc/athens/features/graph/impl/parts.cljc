(ns ^:no-doc athens.features.graph.impl.parts
  "What is missing in a part of the graph, for a client that does not have all of it.

  The server says with each block and page how much there is of it: how many blocks it
  holds, how many link to it, how many are the value of the property with its name. When
  the client has fewer, it asks. `parts` keeps those counts, and the graph that they are
  about, which is without the own edits: one of those can take away what is still in the
  count. It also keeps which questions are asked and answered, and for what count.

      {:graph    db
       :told     {\"p1\" {:holds 5 :link-count 3 :uses 2}}
       :asked    {{:near \"b7\"} 1}
       :answered {{:near \"p1\"} 5}}"
  (:require
    [athens.common-db :as common-db]
    [datascript.core  :as d]))


(def none
  "Of a client that has the whole graph, or nothing."
  {:graph common-db/empty-db :told {} :asked {} :answered {}})


(defn- uid-of
  [record]
  (or (:page/uid record) (:block/uid record)))


(defn- counts
  [{:block/keys [holds link-count] :page/keys [uses] :as record}]
  {:holds      (or holds (:page/holds record) 0)
   :link-count (or link-count (:page/link-count record) 0)
   :uses       (or uses 0)})


(defn- entity
  [db uid]
  (d/entity db [:block/uid uid]))


(defn- pointing-at
  "How many blocks point at the page or block `uid` through `attribute`."
  [db attribute uid]
  (count (d/datoms db :avet attribute (:db/id (entity db uid)))))


(defn- held
  [db uid]
  (+ (count (d/datoms db :eavt (:db/id (entity db uid)) :block/children))
     (pointing-at db :block/property-of uid)))


(defn- here?
  [db uid]
  (let [{:keys [block/string node/title]} (entity db uid)]
    (some? (or string title))))


(defn- page-uid
  [db title]
  (:block/uid (d/entity db [:node/title title])))


(defn- number-for
  "The count that an answer to the question goes with."
  [{:keys [graph told]} {:keys [near links-to links-to-block property]}]
  (cond
    near           (get-in told [near :holds] 0)
    links-to       (get-in told [(page-uid graph links-to) :link-count] 0)
    links-to-block (get-in told [links-to-block :link-count] 0)
    property       (get-in told [(page-uid graph property) :uses] 0)
    :else          0))


(defn- unless-answered
  [parts question]
  (when-not (= (number-for parts question) (get-in parts [:answered question]))
    question))


(defn- under
  "The uids of what is right under a block or page: its properties, and its children when
  `children?`."
  [db uid children?]
  (let [thing (entity db uid)]
    (map :block/uid (concat (:block/_property-of thing) (when children? (:block/children thing))))))


(defn- all-under
  "The uid of a block or page, and those of all under it."
  [db uid]
  (tree-seq (constantly true) #(under db % true) uid))


(defn- all-that-is-shown
  "The block or page, and what is in its properties: a view shows those with it."
  [db uid]
  (cons uid (mapcat #(all-under db %) (under db uid false))))


(defn- fewer?
  "Whether what `here` counts is less than the server told."
  [told uid counted here]
  (let [there (get-in told [uid counted] 0)]
    (and (pos? there) (< (here) there))))


(defn- whole
  "Asks for what is right under a block or page when some of it is not here."
  [{:keys [graph told] :as parts} uid]
  (when (fewer? told uid :holds #(held graph uid))
    (unless-answered parts {:near uid})))


(defn- somewhere?
  "Whether a block or page is in the graph of the server, or in `db`, with the own edits.
  One of those can have made it, or have taken it away."
  [{:keys [graph]} db uid]
  (or (here? graph uid) (here? db uid)))


(defn- what-is-under
  "Asks for all under a block or page when something of it is not here."
  [parts db uid]
  (when uid
    (if (somewhere? parts db uid)
      (some #(whole parts %) (all-that-is-shown db uid))
      (unless-answered parts {:near uid}))))


(defn- links-to
  [{:keys [graph told] :as parts} uid]
  (when (fewer? told uid :link-count #(pointing-at graph :block/refs uid))
    (unless-answered parts (if-some [title (:node/title (entity graph uid))]
                             {:links-to title}
                             {:links-to-block uid}))))


(defn- uses
  "Asks for the values of the property that page `uid` names, or only for those that are
  `value`."
  [{:keys [graph told] :as parts} uid value]
  (when (fewer? told uid :uses #(pointing-at graph :block/key uid))
    (unless-answered parts (cond-> {:property (:node/title (entity graph uid))}
                             value (assoc :value value)))))


(defn- pages-named-after
  "A page, and those with its name in their title: they get another name when it does."
  [db uid]
  (loop [found #{uid}, [uid & more] [uid]]
    (if (nil? uid)
      found
      (let [others (into [] (comp (filter :node/title) (map :block/uid) (remove found))
                         (:block/_refs (entity db uid)))]
        (recur (into found others) (into others more))))))


(defn missing
  "What to ask the server, see `schema/question`, before a read of the graph has all of its
  answer. Nil when nothing is missing. `read` is the name of a function of `graph.core`,
  and `args` what it is called with."
  [{:keys [told] :as parts} db read args]
  (let [[a b] args]
    (when (seq told)
      (case read
        (:block :block-type)  (what-is-under parts db a)
        (:page :has-property) (what-is-under parts db (page-uid db a))
        (:heading :path)      (when-not (somewhere? parts db a) (unless-answered parts {:near a}))
        :siblings             (what-is-under parts db (or (:block/uid (common-db/child-of-or-property-of (entity db a))) a))
        :links-to             (links-to parts a)
        :uses-of-property     (uses parts a nil)
        :blocks-with          (uses parts (page-uid db a) b)
        :values-of            (uses parts (page-uid db a) nil)
        :edited-between       (unless-answered parts {:edited-from a :edited-before b})
        nil))))


(defn- around
  [parts db uid]
  (->> (pages-named-after db uid)
       (mapcat #(all-under db %))
       (mapcat (fn [uid] [(whole parts uid) (links-to parts uid) (uses parts uid nil)]))))


(defn all-missing
  "What to ask the server before the whole answer to a read is here, which is `[read arg...]`
  as for `missing`, or one of these:

  - `[:tree uid]` is a block or page with all under it.
  - `[:around uid]` is what changes when a block or page goes or gets another name: all
    under it, and each text and property that names one of those."
  [{:keys [told] :as parts} db [read uid :as question]]
  (into []
        (comp (filter some?) (distinct))
        (cond
          (empty? told)                      nil
          (not (#{:tree :around} read))      [(missing parts db read (rest question))]
          (not (somewhere? parts db uid))    [(unless-answered parts {:near uid})]
          (= :tree read)                     (map #(whole parts %) (all-under db uid))
          :else                              (around parts db uid))))


(defn neighbours
  "What to ask the server for the pages one link away from page `uid`, nearest first. Nil when that
  was asked before: they are a guess at what is opened next, and views ask for the rest."
  [{:keys [told asked answered]} uid]
  (let [question {:near uid :distance 1 :order :nearest}]
    (when (and (seq told)
               (not (contains? asked question))
               (not (contains? answered question)))
      question)))


(defn- could-be-in?
  "Whether a question that was answered can have this record in its answer now."
  [db {:block/keys [uid property edited]} question]
  (let [{:keys [near edited-from edited-before]} question]
    (cond
      near                (= near uid)
      (:property question) (= property (page-uid db (:property question)))
      edited-from         (let [{:keys [time]} edited] (and time (<= edited-from time) (< time edited-before))))))


(defn told
  "After a change, or a part that came: `change` is what the server said, and `taken` what
  of that went into its graph, which is `db` now. See `records/for-part`."
  [parts db change taken]
  (let [left-out (remove (into #{} (map uid-of) (:put taken)) (map uid-of (:put change)))
        left-out (filter (comp (set left-out) uid-of) (:put change))
        without  (fn [questions]
                   (into {} (remove (fn [[question _]] (some #(could-be-in? db % question) left-out))) questions))]
    (-> (assoc parts :graph db)
        (update :told #(apply dissoc % (:remove taken)))
        (update :told into (map (juxt uid-of counts)) (:put taken))
        (update :asked without)
        (update :answered without))))


(defn asked?
  "Whether the answer to a question is on its way."
  [parts question]
  (contains? (:asked parts) question))


(defn ask
  "When a question is sent."
  [parts question]
  (assoc-in parts [:asked question] (number-for parts question)))


(defn answered
  "After the last part of an answer came. A question that a change could be about since it
  was asked is not answered, and is asked again."
  [{:keys [asked] :as parts} question]
  (cond-> (update parts :asked dissoc question)
    (contains? asked question) (assoc-in [:answered question] (asked question))))


(defn none-asked
  "When no answers will come any more."
  [parts]
  (assoc parts :asked {}))


(defn none-answered
  "When things changed that nobody told of."
  [parts]
  (assoc parts :asked {} :answered {}))
