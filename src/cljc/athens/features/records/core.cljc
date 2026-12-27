(ns athens.features.records.core
  "The graph as records: one flat map for each block and each page, as it is now.

  The server tells a client what changed with the records that are new or different and
  the uids that are gone. That needs no past and no other part of the graph, so a client
  that has only some pages can use it.

      {:block/uid      \"b1\"
       :block/page     \"p1\"            ; the uid of its page
       :block/parent   \"b0\"            ; the uid of what it is under
       :block/order    \"a1\"            ; the blocks under one parent are sorted by this
       :block/property \"p7\"            ; in place of the order: it is the value of the
                                       ; property of its parent that has this page as name
       :block/string   \"its text\"
       :block/open     true
       :block/links    [\"p2\" \"b9\"]     ; the uids of what the text links to
       :block/created  {:time 1700000000000 :user \"u1\" :name \"Ann\"}
       :block/edited   {..}}           ; the last time

      {:page/uid \"p1\" :page/title \"Work\" :page/shortcut \"a0\"
       :page/links [\"p3\"]             ; the uids of what its title links to
       :page/link-count 3              ; how many link to it in the whole graph; one that
                                       ; has a part of the graph cannot count them
       :page/created {..} :page/edited {..}}

  What a record does not have is left out."
  (:require
    [athens.common-db :as common-db]
    [datascript.core  :as d]))


(defn- known
  [m]
  (into {} (remove (comp nil? val)) m))


(defn- signed
  "Who and when, from the entity of an event."
  [event]
  (when event
    (known {:time (-> event :event/time :time/ts)
            :user (:event/user event)
            :name (-> event :event/auth :presence/id)})))


(defn- newest
  [events]
  (when (seq events)
    (last (sort-by (juxt #(:time % 0) #(str (:user %)) #(str (:name %))) (map signed events)))))


(defn- page-of
  "The entity at the top of what `block` is in."
  [block]
  (if-some [parent (common-db/child-of-or-property-of block)]
    (recur parent)
    block))


(defn- links-of
  [refs]
  (vec (sort (map :block/uid refs))))


(defn of
  "The record of the block or page with this uid, or nil when `db` does not have it."
  [db uid]
  (let [{:block/keys [string open order key property-of refs create edits] :node/keys [title] :as entity} (d/entity db [:block/uid uid])]
    (cond
      title
      (known #:page{:uid        uid
                    :title      title
                    :links      (not-empty (links-of refs))
                    :link-count (count (d/datoms db :avet :block/refs (:db/id entity)))
                    :shortcut   (:page/sidebar entity)
                    :created    (signed create)
                    :edited     (newest edits)})

      ;; One without a text is only known by its uid.
      string
      (known #:block{:uid      uid
                     :page     (:block/uid (page-of entity))
                     :parent   (:block/uid (common-db/child-of-or-property-of entity))
                     :order    (when-not property-of order)
                     :property (:block/uid key)
                     :string   string
                     :open     open
                     :links    (links-of refs)
                     :created  (signed create)
                     :edited   (newest edits)}))))


(defn all
  "Every record of `db`."
  [db]
  (into [] (keep #(of db (:v %))) (d/datoms db :aevt :block/uid)))


(defn changed
  "What changed between two dbs: `{:put [records] :remove [uids]}`. `tx-data` has every
  datom that changed on the way."
  [before after tx-data]
  (let [uid     (fn [db e] (common-db/v-by-ea db e :block/uid))
        ref?    #{:block/children :block/refs}
        touched (into #{} (mapcat (fn [[e a v]] (if (ref? a) [e v] [e]))) tx-data)
        moved?  (fn [e]
                  (let [page #(some-> (d/entity % e) page-of :db/id)]
                    (and (uid before e) (uid after e) (not= (page before) (page after)))))
        ;; What is under a block that went to another page went with it.
        touched (into touched (mapcat #(common-db/eids-below after %)) (filter moved? touched))
        uids    (into (sorted-set) (mapcat #(keep (fn [db] (uid db %)) [before after])) touched)]
    {:put    (into [] (keep (fn [uid] (let [record (of after uid)] (when (not= record (of before uid)) record)))) uids)
     :remove (into [] (filter #(and (of before %) (not (of after %)))) uids)}))


(defn- event
  "Transaction data of a new event that says who and when. Records that say the same get
  one event between them."
  [{:keys [time user name]}]
  (known {:event/uid  (pr-str [time user name])
          :event/time (when time {:time/ts time})
          :event/user user
          :event/auth (when name {:presence/id name})}))


(defn- uid-of
  [record]
  (or (:page/uid record) (:block/uid record)))


(defn- retractions
  "What `db` has of a record and `put` does not have."
  [db put]
  (let [uid    (uid-of put)
        entity (d/entity db [:block/uid uid])
        e      (:db/id entity)
        old    (of db uid)
        same?  (fn [& names] (every? #(= (get old %) (get put %)) names))]
    (when e
      (cond-> []
        (not (same? :page/title))    (conj [:db/retract e :node/title])
        (not (same? :page/shortcut)) (conj [:db/retract e :page/sidebar])
        (not (same? :block/open))    (conj [:db/retract e :block/open])
        (not (same? :block/order))   (conj [:db/retract e :block/order])

        (not (same? :block/parent :block/property))
        (into (concat (for [parent (:block/_children entity)] [:db/retract (:db/id parent) :block/children e])
                      [[:db/retract e :block/property-of] [:db/retract e :block/key]]))

        (not (same? :block/created :page/created)) (conj [:db/retract e :block/create])
        (not (same? :block/edited :page/edited))   (conj [:db/retract e :block/edits])
        (not (same? :block/links :page/links))     (conj [:db/retract e :block/refs])))))


(defn- additions
  [{:block/keys [parent property string open order links] :page/keys [title shortcut] :as put}]
  (let [ref       (fn [uid] [:block/uid uid])
        created   (or (:block/created put) (:page/created put))
        edited    (or (:block/edited put) (:page/edited put))]
    (cond-> [(known {:block/uid    (uid-of put)
                     :node/title   title
                     :page/sidebar shortcut
                     :block/string string
                     :block/open   open
                     :block/order  order
                     :block/refs   (not-empty (mapv ref (or links (:page/links put))))
                     :block/create (some-> created event)
                     :block/edits  (some-> edited event)})]
      (and parent (nil? property)) (conj [:db/add (ref parent) :block/children (ref (:block/uid put))])
      property                     (conj {:block/uid         (:block/uid put)
                                          :block/property-of (ref parent)
                                          :block/key         (ref property)}))))


(defn- deepest-first
  "These entities, each before what it is in."
  [entities]
  (let [above  common-db/child-of-or-property-of
        ;; Counted once for each: a page can be thousands of blocks deep.
        depths (reduce (fn [known entity]
                         (let [path (take-while #(and % (not (known (:db/id %)))) (iterate above entity))
                               top  (some-> (last path) above :db/id known)]
                           (into known (map vector (map :db/id (reverse path)) (iterate inc (inc (or top -1)))))))
                       {}
                       entities)]
    (sort-by (comp - depths :db/id) entities)))


(defn tx
  "Transaction data that makes `db` have what is in `:put`, and not have what is in
  `:remove`. A block or page that a record names and that `db` does not have is made
  with a uid only."
  [db {:keys [put remove]}]
  (let [here?   #(d/entity db [:block/uid %])
        ;; What a page or block has goes before it does. Two values of one property
        ;; cannot be without a parent at the same time.
        uids    (into #{} (mapcat (fn [{:block/keys [parent property links] :as record}]
                                    (concat [(uid-of record) parent property] links (:page/links record))))
                      put)]
    (concat
      ;; First, so that a title or a place is free for who gets it.
      (mapcat #(retractions db %) put)
      (for [entity (deepest-first (keep here? remove))] [:db.fn/retractEntity (:db/id entity)])
      (for [uid (disj uids nil) :when (not (here? uid))] {:block/uid uid})
      (mapcat additions put))))


(defn- identity-of
  "What a map of transaction data, or a lookup ref, is about: an attribute and its value."
  [x]
  (if (map? x)
    (some #(find x %) [:block/uid :event/uid :time/ts :presence/id])
    x))


(defn graph
  "The db that has these records only. The same as transacting them into an empty db, in
  a fraction of the time: all datoms are made first, and sorted once."
  [records]
  (let [ids     (volatile! {})
        datoms  (volatile! (transient []))
        add!    (fn [e a v] (vswap! datoms conj! (d/datom e a v)))
        id-of   (fn [x]
                  (let [[a v :as k] (vec (identity-of x))]
                    (or (get @ids k)
                        (let [e (inc (count @ids))]
                          (vswap! ids assoc k e)
                          (add! e a v)
                          e))))
        write!  (fn write!
                  [m]
                  (let [new? (not (contains? @ids (vec (identity-of m))))
                        e    (id-of m)]
                    ;; Events are shared, and all that is known of one is in each map of it.
                    (when (or new? (:block/uid m))
                      (doseq [[a v] (dissoc m (first (identity-of m)))]
                        (cond
                          (map? v)         (add! e a (write! v))
                          (= :block/refs a) (doseq [ref v] (add! e a (id-of ref)))
                          (vector? v)      (add! e a (id-of v))
                          :else            (add! e a v)))
                      (when-some [parent (:block/property-of m)]
                        (add! e :block/property-of+key [(id-of parent) (id-of (:block/key m))])))
                    e))]
    (doseq [record records
            fact   (additions record)]
      (if (map? fact)
        (write! fact)
        (let [[_ e a v] fact]
          (add! (id-of e) a (id-of v)))))
    (d/init-db (persistent! @datoms) (d/schema common-db/empty-db))))
