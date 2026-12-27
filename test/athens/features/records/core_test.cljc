(ns athens.features.records.core-test
  (:require
    [athens.common-db                     :as common-db]
    [athens.common-events                 :as common-events]
    [athens.common-events.generators      :as generators]
    [athens.common-events.graph.atomic    :as atomic-ops]
    [athens.common-events.resolver.atomic :as resolver]
    [athens.common.utils                  :as common-utils]
    [athens.features.records.core         :as records]
    [clojure.test                         :refer [deftest is testing]]
    [clojure.test.check.clojure-test      :refer [defspec]]
    [clojure.test.check.generators        :as gen]
    [clojure.test.check.properties        :as prop]
    [datascript.core                      :as d]))


(defn- by-uid
  [db]
  (into {} (map (juxt #(or (:page/uid %) (:block/uid %)) identity)) (records/all db)))


(defn- event
  [op user time]
  (assoc (common-events/build-atomic-event op)
         :event/create-time time :event/user-uid user :event/presence-id (str "name of " user)))


(defn- change-by
  "The graph after an event, and what changed. The same db and nothing when it cannot be done."
  [db event]
  (try
    (let [{after :db :keys [tx-data]} (resolver/apply-event db event)]
      [after (records/changed db after tx-data)])
    (catch #?(:clj Exception :cljs :default) _
      [db {:put [] :remove []}])))


(defn- change
  [db op user time]
  (change-by db (event op user time)))


(defn- graph
  [& ops]
  (reduce (fn [db [i op]] (first (change db op "u1" (* 1000 (inc i))))) common-db/empty-db (map-indexed vector ops)))


(def ^:private db
  (graph (atomic-ops/make-page-new-op "Work")
         (atomic-ops/make-page-new-op "Status")
         (atomic-ops/make-block-new-op "a" {:page/title "Work" :relation :last})
         (atomic-ops/make-block-save-op "a" "about [[Status]]")
         (atomic-ops/make-block-new-op "b" {:block/uid "a" :relation {:page/title "Status"}})
         (atomic-ops/make-block-save-op "b" "done, see ((a))")))


(def ^:private work (common-db/get-page-uid db "Work"))
(def ^:private status (common-db/get-page-uid db "Status"))


(defn- by
  [time]
  {:time time :user "u1" :name "name of u1"})


(deftest a-record
  (testing "of a block says where it is, what it says, and who made and edited it"
    (is (= #:block{:uid "a" :page work :parent work :order "a0" :string "about [[Status]]" :open true
                   :links [status] :holds 1 :link-count 1 :created (by 3000) :edited (by 5000)}
           (records/of db "a"))))
  (testing "of the value of a property says which one, in place of an order"
    (is (= [work "a" status nil] ((juxt :block/page :block/parent :block/property :block/order) (records/of db "b")))))
  (testing "of a page says how many blocks link to it, are on it, and have a value for it"
    (is (= ["Status" 1 nil 1] ((juxt :page/title :page/link-count :page/holds :page/uses) (records/of db status))))
    (is (= 1 (:page/holds (records/of db work)))))
  (testing "is there for what is in the graph only"
    (is (nil? (records/of db "no such block")))
    (is (= #{work status "a" "b"} (set (keys (by-uid db)))))))


(deftest what-a-graph-has
  (let [part (records/graph (records/pages db))]
    (is (records/in? part (records/of db work)) "other counts do not matter")
    (is (not (records/in? part (assoc (records/of db work) :page/title "Play"))))
    (is (not (records/in? part (records/of db "a"))))))


(deftest what-changed
  (testing "is what has another record now, also a page that gets a link"
    (let [[after {:keys [put remove]}] (change db (atomic-ops/make-block-save-op "a" "no link") "u2" 9000)]
      (is (= [] remove))
      (is (= #{(records/of after "a") (records/of after status)} (set put)))))
  (testing "is all that goes along to another page"
    (let [[_ {:keys [put]}] (change db (atomic-ops/make-block-move-op "a" {:page/title "Status" :relation :last}) "u2" 9000)]
      (is (= [status status] (keep :block/page put)))))
  (testing "is the uids of what is gone"
    (is (= ["a" "b"] (:remove (second (change db (atomic-ops/make-block-remove-op "a") "u2" 9000)))))))


(deftest a-part-of-the-graph
  (let [only-b (:db-after (d/with common-db/empty-db (records/tx common-db/empty-db {:put [(records/of db "b")]})))]
    (testing "has what was put, and no record of what that names"
      (is (= "done, see ((a))" (:block/string (records/of only-b "b"))))
      (is (nil? (records/of only-b "a"))))
    (testing "is completed in any order"
      (let [put (reverse (sort-by :block/uid (records/all db)))]
        (is (= (by-uid db)
               (by-uid (reduce (fn [db record] (:db-after (d/with db (records/tx db {:put [record]}))))
                               only-b put))))))))


(deftest the-pages
  (is (= #{(records/of db work) (records/of db status)} (set (records/pages db)))))


(defn- in-part
  "The part `db` after an operation on the whole graph `server`."
  [server db op]
  (let [[_ change] (change server op "u2" 9000)]
    (:db-after (d/with db (records/tx db (records/for-part db change))))))


(deftest a-change-to-a-part
  (let [[server _] (change db (atomic-ops/make-block-new-op "c" {:page/title "Status" :relation :last}) "u1" 8000)
        no-blocks  (records/graph (records/pages server))
        only-a     (:db-after (d/with no-blocks (records/tx no-blocks {:put [(records/of server "a") (records/of server "b")]})))
        blocks     (fn [db] (set (keep :block/uid (records/all db))))
        new-under  (fn [position] (atomic-ops/make-block-new-op "new" position))]
    (testing "has a new block beside one that is here"
      (is (= #{"a" "b" "new"} (blocks (in-part server only-a (new-under {:page/title "Work" :relation :last}))))))
    (testing "does not have one on a page of which nothing is here"
      (is (= #{} (blocks (in-part server no-blocks (new-under {:page/title "Work" :relation :last})))))
      (is (= #{} (blocks (in-part server no-blocks (new-under {:block/uid "a" :relation :last}))))))
    (testing "has one under a block that is here"
      (is (= #{"a" "b" "new"} (blocks (in-part server only-a (new-under {:block/uid "b" :relation :last}))))))
    (testing "takes away what goes under a block that is not here, with all under it"
      (is (= #{} (blocks (in-part server only-a (atomic-ops/make-block-move-op "a" {:block/uid "c" :relation :last}))))))
    (testing "has a new page"
      (is (= "New" (some #(when (= "New" (:page/title %)) (:page/title %))
                         (records/pages (in-part server no-blocks (atomic-ops/make-page-new-op "New")))))))))


(deftest what-goes-only-from-here
  ;; "a" goes to a page of which nothing is here, and "b" links to it.
  (let [server   (reduce #(first (change %1 %2 "u1" 8000)) db
                         [(atomic-ops/make-block-new-op "l" {:page/title "Work" :relation :last})
                          (atomic-ops/make-block-save-op "l" "at ((a))")
                          (atomic-ops/make-block-new-op "c" {:page/title "Status" :relation :last})])
        client   (records/graph (remove #(= "c" (:block/uid %)) (records/all server)))
        move     (atomic-ops/make-block-move-op "a" {:block/uid "c" :relation :last})
        [server' said] (change server move "u2" 9000)
        part     (in-part server client move)]
    (is (= ["a" "b"] (sort (:drop (records/for-part client said)))))
    (is (= [nil nil] (map #(records/of part %) ["a" "b"])))
    (testing "still has the links to it, now and when it is here again"
      (is (= ["a"] (:block/links (records/of part "l"))))
      (let [again (:db-after (d/with part (records/tx part {:put (map #(records/of server' %) ["c" "a" "b"])})))]
        (is (= (by-uid server') (by-uid again)))))
    (testing "goes with its links when it is deleted"
      (let [[_ change] (change server' (atomic-ops/make-block-remove-op "a") "u2" 9001)
            part       (:db-after (d/with part (records/tx part (records/for-part part change))))]
        (is (nil? (d/entity part [:block/uid "a"])))
        (is (= "at about [[Status]]" (:block/string (records/of part "l"))))))))


(deftest what-is-removed-with-its-properties
  (testing "when many blocks have the same property"
    (dotimes [n 8]
      (let [uids   (for [i (range 10)] [(str (mod (* 7 (+ i n)) 11) "task" i) (str (mod (* 3 (+ i n)) 13) "value" i)])
            before (reduce (fn [db op] (first (change db op "u1" 1)))
                           db
                           (for [[task value] uids
                                 op           [(atomic-ops/make-block-new-op task {:page/title "Work" :relation :last})
                                               (atomic-ops/make-block-new-op value {:block/uid task :relation {:page/title "Status"}})]]
                             op))
            [after change] (change before (atomic-ops/make-page-remove-op "Work") "u2" 2)]
        (is (= (by-uid after) (by-uid (:db-after (d/with before (records/tx before change))))))))))


(deftest a-title-with-a-link
  (let [db (graph (atomic-ops/make-page-new-op "Bob") (atomic-ops/make-page-new-op "about [[Bob]]"))]
    (is (= [(common-db/get-page-uid db "Bob")] (:page/links (records/of db (common-db/get-page-uid db "about [[Bob]]")))))
    (is (= (by-uid db)
           (by-uid (:db-after (d/with common-db/empty-db (records/tx common-db/empty-db {:put (records/all db)}))))))))


(deftest a-title-that-changes
  (let [before (graph (atomic-ops/make-page-new-op "Bob") (atomic-ops/make-page-new-op "about [[Bob]]"))
        uid    (common-db/get-page-uid before "about [[Bob]]")
        [after change] (change before (atomic-ops/make-page-rename-op "about [[Bob]]" "nobody") "u2" 9000)
        client (:db-after (d/with before (records/tx before change)))]
    (is (nil? (:page/links (records/of client uid))) "links to nothing any more")
    (is (= (by-uid after) (by-uid client)))))


(deftest who-made-an-edit
  (let [signs   (for [time [1 2] user ["u1" "u2"] name ["Ann" "Bob"]] {:time time :user user :name name})
        ;; These two have the same hash.
        signs   (concat signs (for [name ["Aa" "BB"]] {:time 3 :user "u1" :name name}))
        put     (map-indexed (fn [i by] #:page{:uid (str "p" i) :title (str "P" i) :created by}) signs)
        client  (:db-after (d/with common-db/empty-db (records/tx common-db/empty-db {:put put})))]
    (is (= (map :page/created put) (map #(:page/created (records/of client (:page/uid %))) put))
        "is what its record says, also when another edit differs in one thing")))


(deftest what-is-very-deep-goes-soon
  (let [uids   (map #(str "b" %) (range 3000))
        before (:db-after (d/with db (for [[parent uid] (map vector (cons status uids) uids)]
                                       {:block/uid parent :block/children [{:block/uid uid :block/string "" :block/order "a0"}]})))
        start  (common-utils/now-ms)
        after  (:db-after (d/with before (records/tx before {:remove (vec uids)})))]
    (is (nil? (records/of after "b2999")))
    (is (> 3000 (- (common-utils/now-ms) start)))))


(deftest several-changes-at-once
  (let [title  (fn [uid title] (assoc (records/of db uid) :page/title title))
        change {:put [(title work "Status") (title status "Work")]}
        after  (:db-after (d/with db (records/tx db change)))]
    (is (= ["Status" "Work"] (map #(:page/title (records/of after %)) [work status]))
        "two pages can have each other's title")))


;; A client that never sees an operation.
(defspec a-client-that-gets-the-records-has-the-graph 200
  (prop/for-all [steps (gen/vector (gen/tuple generators/step (gen/elements ["u1" "u2"])) 1 40)]
                (loop [server common-db/empty-db, client common-db/empty-db, time 1, [[step user] & more] steps]
                  (or (nil? step)
                      (let [[server' change] (change server (generators/op server step) user time)
                            client'          (:db-after (d/with client (records/tx client change)))]
                        (and (= (by-uid server') (by-uid client'))
                             (= (:pages (generators/content server')) (:pages (generators/content client')))
                             (recur server' client' (inc time) more)))))))


;; It has all pages, some with all their blocks, and of the others a block here and there
;; with what that is under. Fewer in a browser, which has to answer the test runner in time.
(defspec a-client-with-a-part-has-that-part-as-it-is #?(:clj 200 :cljs 50)
  (prop/for-all [before (gen/vector generators/step 1 40)
                 after  (gen/vector generators/step 1 20)
                 salt   gen/nat]
                (let [some-of (fn [n uid] (zero? (mod (hash [salt uid]) n)))
                      server  (reduce (fn [db step] (first (change db (generators/op db step) "u1" 1))) common-db/empty-db before)
                      ;; Only the whole graph can count.
                      counted [:page/holds :page/link-count :page/uses :block/holds :block/link-count]
                      known   (fn [db] (update-vals (by-uid db) #(apply dissoc % counted)))
                      counts  (fn [records] (into {} (map (juxt #(or (:page/uid %) (:block/uid %)) #(select-keys % counted))) records))
                      held    (fn [db] (update-vals (by-uid db) #(or (:page/holds %) (:block/holds %) 0)))
                      all     (by-uid server)
                      picked  (into #{} (mapcat (fn [uid] (take-while some? (iterate (comp :block/parent all) uid))))
                                    (filter (partial some-of 5) (keys all)))
                      client  (records/graph (filter #(or (:page/uid %) (some-of 2 (:block/page %)) (picked (:block/uid %))) (vals all)))
                      ;; What has all that is right under it.
                      full    (fn [client server] (let [all (held server)] (into #{} (keep (fn [[uid n]] (when (and (pos? n) (= n (all uid))) uid))) (held client))))]
                  (loop [server server, client client, told (counts (vals all)), before #{}, time 2, [step & more] after]
                    (let [here (known client)
                          all  (known server)
                          full (full client server)]
                      (and (= here (select-keys all (keys here)))
                           (every? #(contains? here %) (keep :block/parent (vals here)))
                           (= (select-keys told (keys here)) (select-keys (counts (records/all server)) (keys here)))
                           (every? #(contains? here %) (keys (filter (comp :page/uid val) all)))
                           ;; It stays so while something is there, unless it went where the client has nothing.
                           (every? #(or (full %) (not (contains? here %)) (zero? (get (held server) % 0))) before)
                           (or (nil? step)
                               (let [[server' change] (change server (generators/op server step) "u2" time)
                                     change (records/for-part client change)]
                                 (recur server'
                                        (:db-after (d/with client (records/tx client change)))
                                        (into told (counts (:put change)))
                                        full
                                        (inc time)
                                        more)))))))))


(deftest the-graph-of-records-needs-no-migration
  (let [conn (d/conn-from-db common-db/empty-db)
        made (records/graph (records/all db))]
    (common-db/reset-conn! conn made)
    (is (identical? made @conn))))


(defspec the-graph-of-all-records-is-the-graph 100
  (prop/for-all [steps (gen/vector generators/step 1 40)
                 more  (gen/vector generators/step 1 10)]
                (let [make   (fn [db steps]
                               (reduce (fn [db [time step]] (first (change db (generators/op db step) "u1" time)))
                                       db
                                       (map-indexed vector steps)))
                      server (make common-db/empty-db steps)
                      client (records/graph (records/all server))
                      ;; Both take the same edits, which need what is unique to be known.
                      edits  (map-indexed (fn [time step] (event (generators/op server step) "u1" time)) more)
                      after  (fn [db] (by-uid (reduce (comp first change-by) db edits)))]
                  (and (= (by-uid server) (by-uid client))
                       (= (after server) (after client))))))
