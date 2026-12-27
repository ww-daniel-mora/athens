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
       :block/holds      2             ; how many blocks are right under it
       :block/link-count 1             ; how many link to it
       :block/created  {:time 1700000000000 :user \"u1\" :name \"Ann\"}
       :block/edited   {..}}           ; the last time

      {:page/uid \"p1\" :page/title \"Work\" :page/shortcut \"a0\"
       :page/links [\"p3\"]             ; the uids of what its title links to
       :page/holds      5
       :page/link-count 3
       :page/uses       2              ; how many blocks are the value of the property that
                                       ; has the name of this page
       :page/created {..} :page/edited {..}}

  What a record does not have is left out, a count of 0 too. The counts are those of the
  whole graph: who has a part of it knows by them whether something is missing."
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


(defn- counts
  [db e]
  (let [in (fn [attribute] (count (d/datoms db :avet attribute e)))]
    (into {} (filter (comp pos? val))
          {:holds      (+ (count (d/datoms db :eavt e :block/children)) (in :block/property-of))
           :link-count (in :block/refs)
           :uses       (in :block/key)})))


(defn of
  "The record of the block or page with this uid, or nil when `db` does not have it."
  [db uid]
  (let [{:block/keys [string open order key property-of refs create edits] :node/keys [title] :as entity} (d/entity db [:block/uid uid])
        {:keys [holds link-count uses]} (some->> (:db/id entity) (counts db))]
    (cond
      title
      (known #:page{:uid        uid
                    :title      title
                    :links      (not-empty (links-of refs))
                    :holds      holds
                    :link-count link-count
                    :uses       uses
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
                     :holds    holds
                     :link-count link-count
                     :created  (signed create)
                     :edited   (newest edits)}))))


(defn- of-each
  [db uids]
  (let [some-of (fn [uids] (into [] (keep #(of db %)) uids))]
    ;; People wait for this when they open Athens.
    #?(:clj  (into [] cat (pmap some-of (partition-all 5000 uids)))
       :cljs (some-of uids))))


(defn in?
  "Whether `db` has what this record says. The counts may be others, as `db` can be a part
  of the graph."
  [db record]
  (let [apart-from-counts #(dissoc % :page/holds :page/link-count :page/uses :block/holds :block/link-count)]
    (= (apart-from-counts record) (apart-from-counts (of db (or (:page/uid record) (:block/uid record)))))))


(defn all
  "Every record of `db`."
  [db]
  (of-each db (map :v (d/datoms db :aevt :block/uid))))


(defn pages
  "The records of all pages of `db`."
  [db]
  (of-each db (map #(common-db/v-by-ea db (:e %) :block/uid) (d/datoms db :aevt :node/title))))


(defn changed
  "What changed between two dbs: `{:put [records] :remove [uids]}`. `tx-data` has every
  datom that changed on the way."
  [before after tx-data]
  (let [uid     (fn [db e] (common-db/v-by-ea db e :block/uid))
        ref?    #{:block/children :block/refs :block/property-of :block/key}
        touched (into #{} (mapcat (fn [[e a v]] (if (ref? a) [e v] [e]))) tx-data)
        moved?  (fn [e]
                  (let [page #(some-> (d/entity % e) page-of :db/id)]
                    (and (uid before e) (uid after e) (not= (page before) (page after)))))
        ;; What is under a block that went to another page went with it.
        touched (into touched (mapcat #(common-db/eids-below after %)) (filter moved? touched))
        uids    (into (sorted-set) (mapcat #(keep (fn [db] (uid db %)) [before after])) touched)]
    {:put    (into [] (keep (fn [uid] (let [record (of after uid)] (when (not= record (of before uid)) record)))) uids)
     :remove (into [] (filter #(and (of before %) (not (of after %)))) uids)}))


(defn- holds-some?
  "Whether there is a block right under the page with this uid."
  [db uid]
  (some? (:holds (some->> (common-db/e-by-av db :block/uid uid) (counts db)))))


(defn- with-a-place
  "The uids of those of the block records whose blocks have a place in the part that `db`
  has, see `for-part`."
  [db records whole-page?]
  (let [by-uid (into {} (map (juxt :block/uid identity)) records)
        here?  (fn [uid] (some? (:block/string (d/entity db [:block/uid uid]))))
        ;; Of a block and all that it is under, the highest that changed says it for all.
        place? (fn [{:block/keys [uid page parent]}]
                 (if (= page parent)
                   ;; All pages are here, also those without any of their blocks.
                   (or (here? uid) (holds-some? db page) (whole-page? page))
                   (here? parent)))]
    (into #{}
          (keep (fn [[uid found]] (when found uid)))
          (reduce (fn [known record]
                    (let [path (into [] (take-while #(and % (not (contains? known (:block/uid %)))))
                                     (iterate (comp by-uid :block/parent) record))
                          top  (some-> (peek path) :block/parent)
                          has? (when (seq path) (if (contains? known top) (known top) (place? (peek path))))]
                      (into known (map (fn [{:block/keys [uid]}] [uid (boolean has?)])) path)))
                  {}
                  records))))


(defn for-part
  "What of a change is about the part of the graph that `db` has: all pages, the blocks that
  are here, and those that go beside or under them. The uid of a block that goes where
  nothing is here is in `:drop`: it is still in the graph, but no longer in this part.

  `whole-page?` tells of the uid of a page without a block here whether that is all of it.
  Someone looks at such a page too, and can be writing on it."
  ([db change]
   (for-part db change (constantly false)))
  ([db {:keys [put remove] :as change} whole-page?]
   (let [blocks (filterv :block/uid put)
         kept   (with-a-place db blocks whole-page?)
         gone   (for [{:block/keys [uid]} blocks
                      :when (not (kept uid))
                      uid   (cons uid (common-db/uids-below db uid))
                      :when (and (not (kept uid)) (of db uid))]
                  uid)]
     (assoc change
            :put    (filterv #(or (:page/uid %) (kept (:block/uid %))) put)
            :drop   (into [] (comp (distinct) (clojure.core/remove (set remove))) gone)))))


(defn- event-uid
  [{:keys [time user name]}]
  (str time " " user " " name))


(defn- event
  "Transaction data of a new event that says who and when. Records that say the same get
  one event between them."
  [{:keys [time user name] :as signed}]
  (known {:event/uid  (event-uid signed)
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
  with a uid only. Of what is in `:drop` the uid stays, as others can link to it."
  [db {:keys [put remove drop]}]
  (let [here?   #(d/entity db [:block/uid %])
        ;; What a page or block has goes before it does. Two values of one property
        ;; cannot be without a parent at the same time.
        uids    (into #{} (mapcat (fn [{:block/keys [parent property links] :as record}]
                                    (concat [(uid-of record) parent property] links (:page/links record))))
                      put)]
    (concat
      ;; First, so that a title or a place is free for who gets it.
      (mapcat #(retractions db %) put)
      (for [uid   drop
            :let  [e (:db/id (here? uid))]
            :when e
            datom (concat (retractions db {:block/uid uid}) [[:db/retract e :block/string]])]
        datom)
      (for [entity (deepest-first (keep here? remove))] [:db.fn/retractEntity (:db/id entity)])
      (for [uid (disj uids nil) :when (not (here? uid))] {:block/uid uid})
      (mapcat additions put))))


(defn- first-time
  "The number of what has this name, from `numbers`, or a new one that `make!` gives."
  [numbers k make!]
  (or (get @numbers k)
      (let [e (make!)]
        (vswap! numbers assoc! k e)
        e)))


(defn graph
  "The db that has these records only. The same as transacting them into an empty db, in
  a fraction of the time: all datoms are made first, and sorted once. Has the version of
  its form from the empty db, or everyone who gets it would migrate it from the start."
  [records]
  (let [start   (vec (d/datoms common-db/empty-db :eavt))
        last-e  (volatile! (reduce max 0 (map :e start)))
        datoms  (volatile! (transient start))
        add!    (fn [e a v] (when (some? v) (vswap! datoms conj! (d/datom e a v))))
        named   (fn [a]
                  (let [numbers (volatile! (transient {}))]
                    (fn [v]
                      (first-time numbers v (fn [] (let [e (vswap! last-e inc)] (add! e a v) e))))))
        thing   (named :block/uid)
        at      (named :time/ts)
        by      (named :presence/id)
        events  (volatile! (transient {}))
        event   (fn [{:keys [time user name] :as signed}]
                  (when signed
                    (let [uid (event-uid signed)]
                      (first-time events uid
                                  (fn []
                                    (let [e (vswap! last-e inc)]
                                      (add! e :event/uid uid)
                                      (add! e :event/time (some-> time at))
                                      (add! e :event/user user)
                                      (add! e :event/auth (some-> name by))
                                      e))))))]
    (doseq [{:block/keys [parent property string open order links] :page/keys [title shortcut] :as record} records]
      (let [e (thing (uid-of record))]
        (add! e :node/title title)
        (add! e :page/sidebar shortcut)
        (add! e :block/string string)
        (add! e :block/open open)
        (add! e :block/order order)
        (add! e :block/create (event (or (:block/created record) (:page/created record))))
        (add! e :block/edits (event (or (:block/edited record) (:page/edited record))))
        (doseq [uid (or links (:page/links record))]
          (add! e :block/refs (thing uid)))
        (cond
          property (let [[parent property] [(thing parent) (thing property)]]
                     (add! e :block/property-of parent)
                     (add! e :block/key property)
                     (add! e :block/property-of+key [parent property]))
          parent   (add! (thing parent) :block/children e))))
    (d/init-db (persistent! @datoms) (d/schema common-db/empty-db))))
