(ns ^:no-doc athens.features.graph.impl.parts
  "What is missing in a part of the graph, for a client that does not have all of it.

  The server says with each block and page how much there is of it: how many blocks it
  holds, how many link to it, how many are the value of the property with its name. When
  the client has fewer, it asks. `parts` keeps those counts, and the graph that they are
  about, which is without the own edits: one of those can take away what is still in the
  count.

  It also keeps which questions are asked and answered. A change can add to an answer
  something that is not here. The uid of each such block or page is kept with the question,
  and only those are asked for. A count does not tell: when one block goes and another
  comes, it is what it was.

  `:gone` has the uids of what the server said is gone, which need not be asked for.

      {:graph    db
       :told     {\"p1\" {:holds 5 :link-count 3 :uses 2}}
       :asked    {{:near \"b7\"} #{}}
       :answered {{:links-to \"Work\"} #{\"b9\"}}
       :gone     #{\"b8\"}}"
  (:require
    [athens.common-db             :as common-db]
    [athens.features.records.core :as records]
    [datascript.core              :as d]))


(def none
  "Of a client that has the whole graph, or nothing."
  {:graph common-db/empty-db :told {} :asked {} :answered {} :gone #{}})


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
  (if-some [e (:db/id (entity db uid))]
    (count (d/datoms db :avet attribute e))
    0))


(defn- held
  [db uid]
  (if-some [e (:db/id (entity db uid))]
    (count (common-db/right-under db e))
    0))


(defn- here?
  [db uid]
  (common-db/known? db uid))


(defn- page-uid
  [db title]
  (:block/uid (d/entity db [:node/title title])))


(defn- unless-answered
  "The question, or what is left to ask when it was answered before, or nil."
  [parts question]
  (let [since (get-in parts [:answered question])]
    (cond
      since                                      (when-some [uid (first since)] {:near uid})
      (contains? (:gone parts) (:near question)) nil
      :else                                      question)))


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


(defn- tree
  "Asks for all under a block or page that is not here. Has nil for what is here."
  [parts db uid]
  (if (somewhere? parts db uid)
    (map #(whole parts %) (all-under db uid))
    [(unless-answered parts {:near uid})]))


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


(defn not-here
  "How many of what the server counts are not here: `:link-count` of a block or page, or
  `:uses` of a page."
  [{:keys [graph told]} uid counted]
  (max 0 (- (get-in told [uid counted] 0)
            (pointing-at graph (counted {:link-count :block/refs :uses :block/key}) uid))))


(defn- pages-named-after
  "A page, and those with its name in their title: they get another name when it does."
  [db uid]
  (loop [found #{uid}, [uid & more] [uid]]
    (if (nil? uid)
      found
      (let [others (into [] (comp (filter :node/title) (map :block/uid) (remove found))
                         (:block/_refs (entity db uid)))]
        (recur (into found others) (into others more))))))


(defn- above
  "The uid of what a block is in, or its own when that is not known."
  [db uid]
  (or (:block/uid (common-db/child-of-or-property-of (entity db uid))) uid))


(defn missing
  "What to ask the server, see `schema/question`, before a read of the graph has all of its
  answer. Nil when nothing is missing. `read` is the name of a function of `graph.core`,
  and `args` what it is called with."
  [{:keys [told] :as parts} db read args]
  (let [[a b] args]
    (when (seq told)
      (case read
        (:block :block-type :property-uid) (what-is-under parts db a)
        :subtree              (when a (some identity (tree parts db a)))
        (:page :has-property) (what-is-under parts db (page-uid db a))
        (:heading :path :in-graph :breadcrumb) (when-not (somewhere? parts db a) (unless-answered parts {:near a}))
        :siblings             (what-is-under parts db (above db a))
        :links-to             (links-to parts a)
        :uses-of-property     (uses parts a nil)
        :blocks-with          (uses parts (page-uid db a) b)
        (:values-of :titles-with) (uses parts (page-uid db a) nil)
        :edited-between       (unless-answered parts {:edited-from a :edited-before b})
        nil))))


(defn- goes-along
  "The uids of a block or page and of all that goes with it: what is under it, and the
  values of the properties that have the name of a page that goes, with all under those."
  [db uid]
  (loop [found #{}, [uid & more] [uid]]
    (cond
      (nil? uid)  found
      (found uid) (recur found more)
      :else       (recur (conj found uid)
                         (into (into more (under db uid true)) (map :block/uid) (:block/_key (entity db uid)))))))


(defn- renamed
  "What names one of these blocks and pages, as text or as property."
  [parts db uids]
  (->> (into #{} (mapcat #(pages-named-after db %)) uids)
       (mapcat (fn [uid] [(links-to parts uid) (uses parts uid nil)]))))


(defn- around
  [parts db uid]
  (let [uids (goes-along db uid)
        ;; The place of each is between those beside it.
        from (into #{} (map #(above db %)) (cons uid (mapcat #(map :block/uid (:block/_key (entity db %))) uids)))]
    (concat (map #(whole parts %) (into uids from))
            (renamed parts db uids))))


(defn all-missing
  "What to ask the server before the whole answer to a read is here, which is `[read arg...]`
  as for `missing`, or one of these:

  - `[:tree uid]` is a block or page with all under it.
  - `[:around uid]` is what changes when a block or page goes: all under it, the values of
    the properties with its name, what is beside those, and each text that names one of them.
  - `[:renamed uid]` is what changes when a page gets another name: each text and property
    that names it."
  [{:keys [told] :as parts} db [read uid :as question]]
  (into []
        (comp (filter some?) (distinct))
        (cond
          (or (empty? told) (nil? uid))            nil
          (not (#{:tree :around :renamed} read))   [(missing parts db read (rest question))]
          (= :tree read)                           (tree parts db uid)
          (not (somewhere? parts db uid))          [(unless-answered parts {:near uid})]
          (= :renamed read)                        (renamed parts db [uid])
          :else                                    (around parts db uid))))


(defn neighbours
  "What to ask the server for the pages one link away from page `uid`, nearest first. Nil when that
  was asked before: they are a guess at what is opened next, and views ask for the rest."
  [{:keys [told asked answered]} uid]
  (let [question {:near uid :distance 1 :order :nearest}]
    (when (and (seq told)
               (not (contains? asked question))
               (not (contains? answered question)))
      question)))


(def ^:private most-since
  "With more than this that came since an answer, all of it is asked for again."
  20)


(defn- by-what-they-name
  "The records of blocks that are not here, to be looked up by what a question names."
  [records]
  (let [by (fn [ks] (reduce (fn [found record] (reduce #(update %1 %2 conj record) found (ks record))) {} records))]
    {:all      records
     :uid      (by (juxt :block/uid))
     :parent   (by (juxt :block/parent))
     :property (by (juxt :block/property))
     :link     (by :block/links)}))


(defn- since
  "The uids of the blocks that these records, see `by-what-they-name`, add to the answer to
  a question. Has `:all` when all of it is to be asked for again."
  [db records {:keys [near links-to links-to-block property value edited-from edited-before]}]
  (let [named (fn [by uid] (when uid (get (records by) uid)))]
    (cond
      near           (if (named :uid near) [:all] (map :block/uid (named :parent near)))
      links-to-block (map :block/uid (named :link links-to-block))
      links-to       (map :block/uid (named :link (page-uid db links-to)))
      ;; With the block that has the property.
      property       (for [{:block/keys [parent string]} (named :property (page-uid db property))
                           :when (or (nil? value) (= value string))]
                       parent)
      edited-from    (for [{:block/keys [uid edited]} (:all records)
                           :let  [{:keys [time]} edited]
                           :when (and time (<= edited-from time) (< time edited-before))]
                       uid))))


(defn- with-since
  "The questions of a map, each with what the records add to its answer. Without those that
  are to be asked again."
  [questions db records]
  (into {}
        (keep (fn [[question before]]
                (let [found (into before (since db records question))]
                  (when-not (or (found :all) (< most-since (count found)))
                    [question found]))))
        questions))


(defn- without-titles
  "The questions of a map without those that name a page by one of these titles."
  [questions titles]
  (into {} (remove (fn [[{:keys [links-to property]} _]] (or (titles links-to) (titles property)))) questions))


(defn whole?
  "Whether all that is right under a page is here, also when that is nothing."
  [{:keys [graph told]} uid]
  (when-some [{:keys [holds]} (told uid)]
    (<= holds (held graph uid))))


(defn told
  "After a change, or a part that came: `change` is what the server said, and `taken` what
  of that went into its graph, which is `db` now. See `records/for-part`."
  [{before :graph :keys [asked answered] :as parts} db change taken]
  (let [parts (-> (assoc parts :graph db)
                  (update :told #(apply dissoc % (concat (:remove taken) (:drop taken))))
                  (update :gone into (:remove change))
                  (update :gone #(reduce disj % (map uid-of (:put change))))
                  (update :told into (map (juxt uid-of counts)) (:put taken)))]
    (if (and (empty? asked) (empty? answered))
      parts
      (let [here     (into #{} (map uid-of) (:put taken))
            left-out (into {} (comp (remove (comp here uid-of)) (map (juxt uid-of identity))) (:put change))
            ;; What went only from here is there still, and is as it was unless the change says so.
            gone     (into [] (comp (remove left-out) (keep #(records/of before %))) (:drop taken))
            not-here (by-what-they-name (into gone (vals left-out)))
            ;; Another page can have the title now.
            titles   (into #{}
                           (keep (fn [uid]
                                   (let [title (:node/title (entity before uid))]
                                     (when (not= title (:node/title (entity db uid))) title))))
                           (concat here (:remove taken)))
            changed  #(-> % (without-titles titles) (with-since db not-here))]
        (-> parts
            (update :asked changed)
            (update :answered changed))))))


(defn asked?
  "Whether the answer to a question is on its way."
  [parts question]
  (contains? (:asked parts) question))


(defn ask
  "When a question is sent."
  [parts question]
  (assoc-in parts [:asked question] #{}))


(defn answered
  "After the last part of an answer came. When a change since it was asked could be about
  all of it, it is not answered, and is asked again."
  [{:keys [asked] :as parts} question]
  (if-some [since (asked question)]
    (let [came (fn [questions] (cond-> questions (= [:near] (keys question)) (update-vals #(disj % (:near question)))))]
      (-> parts
          (update :asked dissoc question)
          (assoc-in [:answered question] since)
          (update :asked came)
          (update :answered came)))
    parts))


(defn refused
  "When the server refused to answer. A read asks again."
  [parts question]
  (update parts :asked dissoc question))


(defn none-asked
  "When no answers will come any more."
  [parts]
  (assoc parts :asked {}))


(defn none-answered
  "When things changed that nobody told of."
  [parts]
  (assoc parts :asked {} :answered {} :gone #{}))
