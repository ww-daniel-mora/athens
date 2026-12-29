(ns athens.features.graph.core-test
  "What reading the graph promises. Uses only its public functions."
  (:require
    [athens.common-db                     :as common-db]
    [athens.common-events                 :as common-events]
    [athens.common-events.graph.atomic    :as atomic-ops]
    [athens.common-events.graph.ops       :as graph-ops]
    [athens.common-events.resolver.atomic :as resolver]
    [athens.db                            :as db]
    [athens.features.graph.core           :as graph]
    [athens.features.records.core         :as records]
    [cljs.test                            :refer-macros [async deftest is testing use-fixtures]]
    [datascript.core                      :as d]
    [reagent.core                         :as r]))


(def ^:private saved (atom nil))


(defn- edit!
  "Applies `op` to the graph, as Ada did it at `time`."
  ([op]
   (edit! 9000 op))
  ([time op]
   (resolver/resolve-transact! db/dsdb (-> (common-events/build-atomic-event op)
                                           (common-events/add-presence "Ada")
                                           (assoc :event/create-time time)))))


(defn- page!
  [time title uid]
  (edit! time (atomic-ops/make-page-new-op title uid)))


(defn- block!
  [time uid position text]
  (edit! time (atomic-ops/make-block-new-op uid position))
  (edit! time (graph-ops/build-block-save-op @db/dsdb uid text)))


(defn- save!
  [time uid text]
  (edit! time (graph-ops/build-block-save-op @db/dsdb uid text)))


(defn- property!
  "Gives the block or page `uid` the property `k` with `value`. Returns the uid of the
  property."
  [time uid k value]
  (let [[property ops] (graph-ops/build-path @db/dsdb [:block/uid uid] [k])]
    (run! #(edit! time %) ops)
    (save! time property value)
    property))


(defn- under
  [uid]
  {:block/uid uid :relation :last})


(defn- on
  [title]
  {:page/title title :relation :last})


;; Trip (trip00001)
;;   plan00001 "pack the [[Maps]]"   type [[Task]], status open
;;     sock00001 "socks"
;;     coat00001 "coat"
;; Diary (diary0001)
;;   note00001 "see ((plan00001)) and [[Maps]]"
;; Maps (maps00001)
(defn- fill!
  []
  (page! 1000 "Trip" "trip00001")
  (page! 1100 "Diary" "diary0001")
  (page! 1200 "Maps" "maps00001")
  (block! 2000 "plan00001" (on "Trip") "pack the [[Maps]]")
  (block! 2100 "coat00001" (under "plan00001") "coat")
  (block! 2200 "sock00001" {:block/uid "plan00001" :relation :first} "socks")
  (property! 2300 "plan00001" ":entity/type" "[[Task]]")
  (property! 2400 "plan00001" "status" "open")
  (block! 3000 "note00001" (on "Diary") "see ((plan00001)) and [[Maps]]"))


(use-fixtures :each
  {:before (fn []
             (reset! saved @db/dsdb)
             (d/reset-conn! db/dsdb @(common-db/create-conn))
             (graph/follow!)
             (fill!))
   :after  (fn []
             (graph/pause!)
             (graph/forget!)
             (graph/on-missing! (constantly false))
             (d/reset-conn! db/dsdb @saved))})


(defn- following
  "Every answer a view gets from `ask`, before and after `change!`."
  [ask change!]
  (let [answers (atom [])
        view    (r/track! #(swap! answers conj (ask)))]
    (change!)
    (r/flush)
    (r/dispose! view)
    @answers))


(defn- still?
  "Whether a view of `ask` gets no new answer from `change!`."
  [ask change!]
  (= 1 (count (following ask change!))))


(defn- by-page
  "What a grouped answer shows: the uids under each page title."
  [groups]
  (when groups
    (into {} (map (fn [[title blocks]] [title (set (map :block/uid blocks))])) groups)))


(defn- uids
  [blocks]
  (map :block/uid blocks))


(deftest the-graph-as-a-view-follows-it
  (testing "a view updates when the answer changes"
    (is (= ["socks" "wool socks"]
           (following #(:block/string (graph/block "sock00001")) #(save! 4000 "sock00001" "wool socks")))))
  (testing "a view stays still when something else changes"
    (is (still? #(graph/block "coat00001") #(save! 4100 "note00001" "nothing"))))
  (testing "anything else gets the answer as it is at that moment"
    (is (= "coat" (:block/string (graph/block "coat00001"))))
    (save! 4200 "coat00001" "rain coat")
    (is (= "rain coat" (:block/string (graph/block "coat00001")))))
  (testing "also while a view reads the same"
    (let [view (r/track! #(graph/block "coat00001"))]
      (save! 4300 "coat00001" "parka")
      (is (= "parka" (:block/string (graph/block "coat00001"))))
      (r/dispose! view))))


(deftest pausing
  (let [change! #(do (graph/pause!)
                     (save! 4000 "sock00001" "wool socks")
                     (save! 4100 "coat00001" "rain coat")
                     (r/flush))
        ask     #(mapv (fn [uid] (:block/string (graph/block uid))) ["sock00001" "coat00001"])
        answers (atom [])
        view    (r/track! #(swap! answers conj (ask)))]
    (testing "stops views from updating when the graph changes"
      (change!)
      (is (= [["socks" "coat"]] @answers)))
    (testing "ends with follow!, which shows everything that changed meanwhile"
      (graph/follow!)
      (r/flush)
      (is (= ["wool socks" "rain coat"] (last @answers))))
    (testing "ends with follow!, after which views update again"
      (save! 4200 "coat00001" "parka")
      (r/flush)
      (is (= ["wool socks" "parka"] (last @answers))))
    (r/dispose! view)))


(deftest following-a-graph-that-was-replaced
  (testing "shows it"
    (is (= ["socks" "new socks"]
           (following #(:block/string (graph/block "sock00001"))
                      #(let [other (:db (resolver/apply-event
                                          @db/dsdb
                                          (common-events/build-atomic-event
                                            (graph-ops/build-block-save-op @db/dsdb "sock00001" "new socks"))))]
                         (graph/pause!)
                         (d/reset-conn! db/dsdb other)
                         (graph/follow!)))))))


(deftest a-block
  (let [block (graph/block "plan00001")]
    (testing "has its uid, number, text and whether it is open"
      (is (= "plan00001" (:block/uid block)))
      (is (= (:db/id (d/entity @db/dsdb [:block/uid "plan00001"])) (:db/id block)))
      (is (= "pack the [[Maps]]" (:block/string block)))
      (is (true? (:block/open block)))
      (edit! (atomic-ops/make-block-open-op "plan00001" false))
      (is (false? (:block/open (graph/block "plan00001")))))
    (testing "has its properties by name"
      (is (= {":entity/type" "[[Task]]" "status" "open"}
             (update-vals (:block/properties block) :block/string)))
      (is (= "status" (get-in block [:block/properties "status" :block/key :node/title]))))
    (testing "has the properties in one place only"
      (is (not (contains? block :block/_property-of))))
    (testing "says who created it, and when"
      (is (= "Ada" (get-in block [:block/create :event/auth :presence/id])))
      (is (= 2000 (get-in block [:block/create :event/time :time/ts]))))
    (testing "says when it was edited"
      (save! 5000 "plan00001" "pack the [[Maps]] now")
      (let [times (set (map #(get-in % [:event/time :time/ts]) (:block/edits (graph/block "plan00001"))))]
        (is (contains? times 5000))
        (is (contains? times 2000))))
    (testing "has the uids of its children in order"
      (is (= ["sock00001" "coat00001"] (uids (:block/children block))))))
  (testing "is nil when there is none"
    (is (nil? (graph/block "gone00001")))
    (is (nil? (graph/block nil))))
  (testing "that is a property has the name of it"
    (let [color (property! 5500 "coat00001" "color" "red")]
      (is (= "color" (get-in (graph/block color) [:block/key :node/title])))))
  (testing "has all that is below its properties, in order"
    (let [size  (property! 5600 "coat00001" "size" "")
          _     (block! 5610 "larg00001" (under size) "large")
          _     (block! 5620 "smal00001" {:block/uid size :relation :first} "small")
          _     (property! 5630 "larg00001" "chest" "120")
          size  (get-in (graph/block "coat00001") [:block/properties "size"])
          large (last (:block/children size))]
      (is (= ["small" "large"] (map :block/string (:block/children size))))
      (is (= "120" (get-in large [:block/properties "chest" :block/string])))
      (is (not (contains? size :block/_property-of)))
      (is (not (contains? large :block/_property-of)))))
  (testing "of the uid of a page has no title"
    (is (= "trip00001" (:block/uid (graph/block "trip00001"))))
    (is (nil? (:node/title (graph/block "trip00001")))))
  (testing "leaves a view still when the text of a child changes"
    (is (still? #(graph/block "plan00001") #(save! 6000 "coat00001" "parka")))))


(deftest a-subtree
  (let [subtree (graph/subtree "plan00001")]
    (testing "has the uid and text of each block, at every level, in order"
      (is (= "plan00001" (:block/uid subtree)))
      (is (= "pack the [[Maps]]" (:block/string subtree)))
      (is (= ["sock00001" "coat00001"] (uids (:block/children subtree))))
      (is (= ["socks" "coat"] (map :block/string (:block/children subtree))))
      ;; Each new one comes first, so the order is not that of making them.
      (doseq [[time uid text] [[4000 "wool00001" "wool"] [4001 "silk00001" "silk"] [4002 "flax00001" "flax"]]]
        (block! time uid {:block/uid "sock00001" :relation :first} text))
      (is (= [["flax00001" "flax"] ["silk00001" "silk"] ["wool00001" "wool"]]
             (->> (graph/subtree "plan00001") :block/children first :block/children
                  (map (juxt :block/uid :block/string))))))
    (testing "has no properties"
      (is (nil? (:block/properties subtree)))
      (is (nil? (:block/_property-of subtree)))))
  (testing "is nil when there is none"
    (is (nil? (graph/subtree "nothing00"))))
  (testing "of the uid of a page has no title"
    (is (= "trip00001" (:block/uid (graph/subtree "trip00001"))))
    (is (nil? (:node/title (graph/subtree "trip00001")))))
  (testing "updates a view when the text of a block inside changes"
    (is (= ["coat" "parka"] (following #(-> (graph/subtree "plan00001") :block/children last :block/string)
                                       #(save! 6000 "coat00001" "parka")))))
  (testing "leaves a view still when something else changes"
    (is (still? #(graph/subtree "plan00001") #(save! 6100 "note00001" "nothing")))))


(deftest a-page
  (edit! (atomic-ops/make-shortcut-new-op "Trip"))
  (property! 4000 "trip00001" "when" "June")
  (block! 4100 "last00001" (on "Trip") "leave")
  (block! 4200 "frst00001" {:page/title "Trip" :relation :first} "book")
  (let [page (graph/page "Trip")]
    (testing "has its uid and title"
      (is (= "trip00001" (:block/uid page)))
      (is (= "Trip" (:node/title page))))
    (testing "has its properties by name"
      (is (= {"when" "June"} (update-vals (:block/properties page) :block/string))))
    (testing "has its place among the shortcuts"
      (is (= (:page/sidebar (d/entity @db/dsdb [:node/title "Trip"])) (:page/sidebar page)))
      (is (some? (:page/sidebar page))))
    (testing "has the uids of its children in order"
      (is (= ["frst00001" "plan00001" "last00001"] (uids (:block/children page))))))
  (testing "is nil when there is none"
    (is (nil? (graph/page "Nowhere")))
    (is (nil? (graph/page nil))))
  (testing "leaves a view still when the text of a child changes"
    (is (still? #(graph/page "Trip") #(save! 5000 "last00001" "go"))))
  (testing "updates a view when a child is added"
    (is (= [3 4] (following #(count (:block/children (graph/page "Trip")))
                            #(block! 5100 "more00001" (on "Trip") "more"))))))


(deftest a-heading
  (testing "of a block has its uid and text, and no more"
    (is (= {:block/uid "coat00001" :block/string "coat"}
           (dissoc (graph/heading "coat00001") :db/id))))
  (testing "of a page has its uid and title"
    (is (= {:block/uid "trip00001" :node/title "Trip"}
           (dissoc (graph/heading "trip00001") :db/id))))
  (testing "is nil when there is none"
    (is (nil? (graph/heading "gone00001")))
    (is (nil? (graph/heading nil))))
  (testing "leaves a view still when the block gets a child"
    (is (still? #(graph/heading "coat00001") #(block! 4000 "butn00001" (under "coat00001") "button")))))


(deftest the-uid-of-a-page
  (testing "is nil until there is a page with the title"
    (is (nil? (graph/page-uid "Later")))
    (is (= [nil "late00001"] (following #(graph/page-uid "Later") #(page! 4000 "Later" "late00001")))))
  (testing "leaves a view still when the page gets a block"
    (is (still? #(graph/page-uid "Later") #(block! 4100 "more00001" (on "Later") "more")))))


(deftest the-type
  (testing "is the text of the entity type property"
    (is (= "[[Task]]" (graph/block-type "plan00001")))
    (property! 4000 "trip00001" ":entity/type" "[[Journey]]")
    (is (= "[[Journey]]" (graph/block-type "trip00001"))))
  (testing "is nil when there is none"
    (is (nil? (graph/block-type "coat00001")))
    (is (nil? (graph/block-type "gone00001")))
    (is (nil? (graph/block-type nil))))
  (testing "leaves a view still when the text or another property changes"
    (is (still? #(graph/block-type "plan00001")
                #(do (save! 4100 "plan00001" "pack")
                     (property! 4200 "plan00001" "status" "done"))))))


(deftest what-a-block-is-inside-of
  (testing "goes from the page down to its parent"
    (is (= [["trip00001" "Trip" nil] ["plan00001" nil "pack the [[Maps]]"]]
           (map (juxt :block/uid :node/title :block/string) (graph/path "sock00001"))))
    (is (vector? (graph/path "sock00001"))))
  (testing "goes through properties"
    (let [property (property! 4000 "coat00001" "color" "red")]
      (is (= ["trip00001" "plan00001" "coat00001"] (uids (graph/path property))))))
  (testing "is empty for a page, and when there is no such block"
    (is (= [] (graph/path "trip00001")))
    (is (= [] (graph/path "gone00001")))
    (is (= [] (graph/path nil))))
  (testing "leaves a view still when the block itself changes"
    (is (still? #(graph/path "sock00001") #(save! 4100 "sock00001" "wool socks"))))
  (testing "updates a view when the block moves"
    (is (= [["trip00001" "plan00001"] ["diary0001"]]
           (following #(uids (graph/path "sock00001"))
                      #(edit! (atomic-ops/make-block-move-op "sock00001" (on "Diary"))))))))


(deftest the-blocks-beside-a-block
  (testing "are in order, with the block itself"
    (is (= ["sock00001" "coat00001"] (graph/siblings "coat00001" false)))
    (is (vector? (graph/siblings "coat00001" false))))
  (testing "have the properties first when asked"
    (let [color (property! 4000 "coat00001" "color" "red")
          size  (property! 4010 "coat00001" "size" "L")]
      (block! 4020 "pock00001" (under "coat00001") "pocket")
      (is (= [color size "pock00001"] (graph/siblings "pock00001" true)))
      (is (= [color size "pock00001"] (graph/siblings size true)))
      (is (= ["pock00001"] (graph/siblings size false)))
      (is (= ["pock00001"] (graph/siblings "pock00001" false)))))
  (testing "leave out the properties that belong to the type of the parent"
    (let [fields (property! 4110 (graph/page-uid "Task") ":type/properties" "")
          color  (property! 4120 "plan00001" "color" "red")]
      (block! 4130 "stat00001" (under fields) "[[status]]")
      (is (= [color "sock00001" "coat00001"] (graph/siblings "coat00001" true)))))
  (testing "are none for a page, and when there is no such block"
    (is (= [] (graph/siblings "trip00001" true)))
    (is (= [] (graph/siblings "gone00001" true)))
    (is (= [] (graph/siblings nil false))))
  (testing "leave a view still when their text changes"
    (is (still? #(graph/siblings "sock00001" false) #(save! 4100 "coat00001" "parka"))))
  (testing "update a view when one moves away"
    (is (= [["sock00001" "coat00001"] ["sock00001"]]
           (following #(graph/siblings "sock00001" false)
                      #(edit! (atomic-ops/make-block-move-op "coat00001" (on "Diary"))))))))


(deftest links
  (block! 4000 "todo00001" (on "Trip") "[[Maps]] again")
  (testing "are grouped by the page they are on"
    (is (= {"Diary" #{"note00001"} "Trip" #{"plan00001" "todo00001"}}
           (by-page (graph/links-to "maps00001")))))
  (testing "have what they are inside of"
    (is (= ["trip00001" "plan00001"]
           (do (save! 5100 "coat00001" "coat for [[Diary]]")
               (uids (:block/parents (first (second (first (graph/links-to "diary0001"))))))))))
  (testing "have their text, whether they are open, and what is directly in them"
    (let [plan (->> (get (into {} (graph/links-to "maps00001")) "Trip")
                    (some #(when (= "plan00001" (:block/uid %)) %)))]
      (is (= "pack the [[Maps]]" (:block/string plan)))
      (is (true? (:block/open plan)))
      (is (= ["sock00001" "coat00001"] (uids (:block/children plan))))
      (is (= #{":entity/type" "status"} (set (keys (:block/properties plan)))))))
  (testing "are found for a block as for a page"
    (is (= {"Diary" #{"note00001"}} (by-page (graph/links-to "plan00001")))))
  (testing "are nil when there are none"
    (is (nil? (graph/links-to "sock00001")))
    (is (nil? (graph/links-to "gone00001"))))
  (testing "update a view when a block joins or leaves"
    (is (= [{"Diary" #{"note00001"}} {"Diary" #{"note00001"} "Trip" #{"sock00001"}}]
           (map by-page (following #(graph/links-to "plan00001")
                                   #(save! 5200 "sock00001" "for ((plan00001))"))))))
  (testing "leave a view still when something else changes"
    (is (still? #(graph/links-to "plan00001") #(save! 5300 "todo00001" "later"))))
  (testing "show a new page title when asked again"
    (edit! (atomic-ops/make-page-rename-op "Diary" "Journal"))
    (is (contains? (by-page (graph/links-to "plan00001")) "Journal"))))


(deftest uses-of-a-property
  (let [first-use  (property! 4000 "trip00001" "status" "planned")
        second-use (graph/block "plan00001")
        second-uid (get-in second-use [:block/properties "status" :block/uid])
        status     (graph/page-uid "status")]
    (testing "are the properties named after the page, grouped by their page"
      (is (= {"Trip" #{first-use second-uid}} (by-page (graph/uses-of-property status)))))
    (testing "are nil when there are none"
      (is (nil? (graph/uses-of-property "maps00001")))
      (is (nil? (graph/uses-of-property "gone00001"))))
    (testing "update a view when one is added"
      (is (= [1 2] (following #(count (graph/uses-of-property status))
                              #(property! 4100 "note00001" "status" "read")))))))


(defn- server-graph
  "The graph a client gets after these `[time op]`."
  [edits]
  (-> (reduce (fn [db [time op]]
                (:db (resolver/apply-event db (assoc (common-events/build-atomic-event op) :event/create-time time))))
              common-db/empty-db
              edits)
      records/all
      records/graph))


(deftest the-blocks-edited-on-a-day
  (d/reset-conn! db/dsdb (server-graph [[100 (atomic-ops/make-page-new-op "Page")]
                                        [100 (atomic-ops/make-block-new-op "a" {:page/title "Page" :relation :last})]
                                        [100 (atomic-ops/make-block-new-op "b" {:page/title "Page" :relation :last})]
                                        [150 (atomic-ops/make-block-save-op "a" "one")]
                                        [250 (atomic-ops/make-block-save-op "b" "two")]]))
  (let [found (fn [from before also]
                (set (mapcat (fn [[_ blocks]] (map :block/uid blocks))
                             (graph/edited-between from before also))))]
    (testing "their last edit is on it"
      (is (= #{"b"} (found 200 300 [])))
      (is (= #{} (found 300 400 []))))
    (testing "the server knows of an edit before their last one"
      (is (= #{"a" "b"} (found 100 200 ["b"])))
      (is (= #{"a"} (found 100 200 ["gone"]))))
    (testing "the start counts and the end does not"
      (is (= #{"b"} (found 250 251 [])))
      (is (= #{} (found 200 250 []))))
    (testing "a block is listed once"
      (is (= [["Page" ["a"]]]
             (map (fn [[title blocks]] [title (uids blocks)]) (graph/edited-between 100 200 ["a"])))))
    (testing "nothing is nil"
      (is (nil? (graph/edited-between 300 400 []))))))


(deftest edited-between-as-a-view-follows-it
  (testing "updates when a block joins"
    (is (= [nil {"Trip" #{"coat00001"}}]
           (map by-page (following #(graph/edited-between 7000 8000 [])
                                   #(save! 7500 "coat00001" "parka"))))))
  (testing "leaves a view still when something else changes"
    (is (still? #(graph/edited-between 7000 8000 []) #(page! 7600 "Empty" "empty0001")))
    (is (still? #(graph/edited-between 8000 9000 []) #(page! 7700 "Blank" "blank0001")))))


(defn- pinned
  "The titles of the shortcuts, after a check that they come by their order."
  []
  (let [shortcuts (graph/shortcuts)]
    (is (= (sort (map first shortcuts)) (map first shortcuts)))
    (map second shortcuts)))


(deftest the-shortcuts
  (testing "are none when no page is pinned"
    (is (empty? (graph/shortcuts))))
  (testing "are the pinned pages in order"
    (edit! (atomic-ops/make-shortcut-new-op "Trip"))
    (edit! (atomic-ops/make-shortcut-new-op "Diary"))
    (edit! (atomic-ops/make-shortcut-new-op "Maps"))
    (is (= ["Trip" "Diary" "Maps"] (pinned)))
    (edit! (atomic-ops/make-shortcut-move-op "Maps" {:page/title "Trip" :relation :before}))
    (is (= ["Maps" "Trip" "Diary"] (pinned))))
  (testing "leave a view still when something else changes"
    (is (still? graph/shortcuts #(save! 4000 "coat00001" "parka")))))


(deftest the-titles
  (testing "are those of all pages, sorted"
    (page! 4000 "Atlas" "atlas0001")
    ;; The pages that the properties made are among them.
    (is (= [":entity/type" "Atlas" "Diary" "Maps" "Task" "Trip" "status"] (graph/titles)))
    (is (vector? (graph/titles))))
  (testing "update a view when a page is added"
    (is (= [false true] (map #(contains? (set %) "Zoo")
                             (following graph/titles #(page! 4100 "Zoo" "zoo000001"))))))
  (testing "leave a view still when a text changes"
    (is (still? graph/titles #(save! 4200 "coat00001" "parka")))))


(deftest what-has-a-property-with-a-value
  (property! 4000 "trip00001" "status" "open")
  (property! 4100 "note00001" "status" "opened")
  (testing "are the blocks and pages that have exactly that text"
    (is (= #{"plan00001" "trip00001"} (set (uids (graph/blocks-with "status" "open")))))
    (is (vector? (graph/blocks-with "status" "open"))))
  (testing "each is as block gives it"
    (is (= (graph/block "plan00001")
           (first (filter #(= "plan00001" (:block/uid %)) (graph/blocks-with "status" "open"))))))
  (testing "is empty when there are none"
    (is (= [] (graph/blocks-with "status" "closed")))
    (is (= [] (graph/blocks-with "colour" "open"))))
  (testing "updates a view when one of them changes"
    (is (= ["pack the [[Maps]]" "packed"]
           (following #(some (fn [b] (when (= "plan00001" (:block/uid b)) (:block/string b)))
                             (graph/blocks-with "status" "open"))
                      #(save! 4200 "plan00001" "packed")))))
  (testing "leaves a view still when something else changes"
    (is (still? #(graph/blocks-with "status" "open") #(save! 4300 "coat00001" "parka")))))


(deftest the-values-of-a-property
  (property! 4000 "trip00001" "status" "open")
  (property! 4100 "note00001" "status" "done")
  (testing "are each text once"
    (is (= ["done" "open"] (sort (graph/values-of "status")))))
  (testing "are none for a property that is nowhere"
    (is (empty? (graph/values-of "colour"))))
  (testing "update a view when there is a new one"
    (is (= [2 3] (following #(count (graph/values-of "status"))
                            #(property! 4200 "coat00001" "status" "lost")))))
  (testing "leave a view still when something else changes"
    (is (still? #(graph/values-of "status") #(save! 4300 "coat00001" "parka")))))


(deftest whether-a-page-has-a-property
  (testing "is no until it has it"
    (is (= [false true] (following #(graph/has-property? "Trip" "status")
                                   #(property! 4000 "trip00001" "status" "open")))))
  (testing "is no for another property, a block's property, no page and no title"
    (is (false? (graph/has-property? "Trip" "colour")))
    (is (false? (graph/has-property? "Diary" "status")))
    (is (false? (graph/has-property? "Nowhere" "status")))
    (is (false? (graph/has-property? nil "status"))))
  (testing "leaves a view still while it is no"
    (is (still? #(graph/has-property? "Diary" "status") #(property! 4050 "diary0001" "mood" "good"))))
  (testing "leaves a view still when the value changes"
    (is (still? #(graph/has-property? "Trip" "status")
                #(property! 4100 "trip00001" "status" "done")))))


(defn- receive!
  "Puts the records of these uids of the graph `server` in the graph here."
  [server & uids]
  (let [change {:put (mapv #(records/of server %) uids)}]
    (d/transact! db/dsdb (records/tx @db/dsdb change))
    (graph/told! @db/dsdb change change)))


(defn- pages-only!
  "Leaves the pages, and returns the graph as it was."
  []
  (let [server @db/dsdb
        change {:put (records/pages server)}]
    (d/reset-conn! db/dsdb (records/graph (:put change)))
    (graph/told! @db/dsdb change change)
    server))


(deftest what-is-missing-in-a-part-of-the-graph
  (testing "is nothing with the whole graph"
    (is (false? (graph/loading? :page "Trip"))))
  (let [server (pages-only!)]
    (testing "is loading, until it is here"
      (is (= [true false]
             (following #(graph/loading? :page "Trip")
                        #(receive! server "plan00001")))))
    (testing "is not loading any more when the server has answered, whatever that was"
      (async done
             (graph/on-missing! (constantly true))
             (graph/links-to "maps00001")
             (js/setTimeout (fn []
                              (is (graph/loading? :links-to "maps00001"))
                              (graph/answered! {:links-to "Maps"})
                              (is (not (graph/loading? :links-to "maps00001")))
                              (testing "but is when changes were missed"
                                (graph/connected! true)
                                (is (graph/loading? :links-to "maps00001")))
                              (done))
                            20)))))


(deftest a-question-that-could-not-be-sent
  (async done
         (let [asked (atom [])
               view  (do (pages-only!)
                         ;; One that brought no answers.
                         (graph/connected! false)
                         (r/track! #(graph/page "Trip")))
               later (fn [f] (js/setTimeout (fn [] (r/flush) (f)) 20))]
           (later (fn []
                    (graph/on-missing! (fn [question] (swap! asked conj question) true))
                    (is (= [] @asked))
                    (graph/connected! false)
                    (r/flush)
                    (later (fn []
                             (testing "is asked at the next connection, once"
                               (is (= [{:near "trip00001"}] @asked)))
                             (graph/page "Trip")
                             (later (fn []
                                      (is (= 1 (count @asked)))
                                      (r/dispose! view)
                                      (done))))))))))


(deftest what-changes-when-something-goes
  (testing "is all here with the whole graph"
    (is (graph/all-here? [[:around "trip00001"] [:tree "plan00001"] [:page "Trip"]])))
  (let [server (pages-only!)
        asked  (atom [])
        said   (atom [])
        when!  #(graph/when-here! [[:around "sock00001"]] (fn [] (swap! said conj :here)) (fn [] (swap! said conj :not-here)))]
    (testing "is not here without a connection"
      (is (not (graph/all-here? [[:around "sock00001"]])))
      (when!)
      (is (= [:not-here] @said)))
    (testing "is asked for, and then all is here"
      (graph/on-missing! (fn [question] (swap! asked conj question) true))
      (reset! said [])
      (when!)
      (is (= [[] [{:near "sock00001"}]] [@said @asked]))
      (receive! server "trip00001")
      (receive! server "plan00001")
      (receive! server "sock00001")
      (graph/answered! {:near "sock00001"})
      (is (= [[] {:near "plan00001"}] [@said (last @asked)]) "what is beside it too")
      (apply receive! server (common-db/uids-below server "plan00001"))
      (graph/answered! {:near "plan00001"})
      (is (= [:here] @said))
      (when!)
      (is (= [:here :here] @said) "at once"))
    (testing "is not here when the connection is lost before the answer"
      (reset! said [])
      (graph/when-here! [[:block "note00001"]] #(swap! said conj :here) #(swap! said conj :not-here))
      (is (= [] @said))
      (graph/connection-lost!)
      (is (= [:not-here] @said)))
    (testing "is not here when the server refuses to answer"
      (reset! said [])
      (graph/when-here! [[:block "note00001"]] #(swap! said conj :here) #(swap! said conj :not-here))
      (graph/refused! {:near "note00001"})
      (is (= [:not-here] @said)))))


(deftest a-page-of-which-all-is-here
  (let [server (pages-only!)
        trip   (graph/page-uid "Trip")]
    (is (not (graph/whole-page? trip)))
    (apply receive! server (map :block/uid (records/all server)))
    (is (graph/whole-page? trip))))


(deftest how-many-there-are
  (testing "with the whole graph"
    (is (= [2 1 0 0] (map graph/link-count ["maps00001" "plan00001" "sock00001" "gone00001"])))
    (is (pos? (graph/use-count (graph/page-uid "status")))))
  (let [uses   (graph/use-count (graph/page-uid "status"))
        server (pages-only!)]
    (testing "is known without them, and nothing is asked"
      (is (= [2 uses] [(graph/link-count "maps00001") (graph/use-count (graph/page-uid "status"))])))
    (testing "is the same when they come"
      (apply receive! server (map :block/uid (records/all server)))
      (is (= 2 (graph/link-count "maps00001"))))
    (testing "follows what is written here"
      (is (= [2 3] (following #(graph/link-count "maps00001") #(block! 4000 "todo00001" (on "Trip") "[[Maps]] again")))))))


(deftest what-is-near-a-page
  (async done
         (let [server (pages-only!)
               asked  (atom [])]
           (graph/on-missing! (fn [question] (swap! asked conj question) true))
           (graph/load-neighbours! "trip00001")
           (js/setTimeout (fn []
                            (testing "waits for the page itself"
                              (is (= [] @asked)))
                            (receive! server "plan00001" "sock00001" "coat00001")
                            (graph/answered! {:near "trip00001"})
                            (is (not (graph/loading? :block "trip00001")))
                            (graph/load-neighbours! "trip00001")
                            (graph/load-neighbours! "trip00001")
                            (js/setTimeout (fn []
                                             (testing "is asked for once"
                                               (graph/load-neighbours! "trip00001")
                                               (is (= [{:near "trip00001" :distance 1 :order :nearest}] @asked)))
                                             (done))
                                           300))
                          300))))


(deftest whether-something-is-in-the-graph
  (testing "is yes for a block, a page and a property"
    (is (true? (graph/in-graph? "coat00001")))
    (is (true? (graph/in-graph? "trip00001")))
    (is (true? (graph/in-graph? (get-in (graph/block "plan00001") [:block/properties "status" :block/uid])))))
  (testing "is no for a uid that nothing has, and for nil"
    (is (false? (graph/in-graph? "gone00001")))
    (is (false? (graph/in-graph? nil))))
  (testing "updates a view when the block is made, and when it is removed"
    (is (= [false true] (following #(graph/in-graph? "late00001")
                                   #(block! 4000 "late00001" (on "Trip") "later"))))
    (is (= [true false] (following #(graph/in-graph? "late00001")
                                   #(edit! (graph-ops/build-block-remove-op @db/dsdb "late00001"))))))
  (testing "leaves a view still when the text changes"
    (is (still? #(graph/in-graph? "coat00001") #(save! 4100 "coat00001" "parka")))))


(deftest the-title-of-a-page
  (testing "is that of the page with the uid"
    (is (= "Trip" (graph/page-title "trip00001"))))
  (testing "is nil for a block, and when there is no such page"
    (is (nil? (graph/page-title "coat00001")))
    (is (nil? (graph/page-title "gone00001")))
    (is (nil? (graph/page-title nil))))
  (testing "leaves a view still when a text changes"
    (is (still? #(graph/page-title "coat00001") #(save! 4000 "coat00001" "parka")))
    (is (still? #(graph/page-title "trip00001") #(save! 4100 "coat00001" "cape"))))
  (testing "updates a view when the page gets another one"
    (is (= ["Trip" "Tour"] (following #(graph/page-title "trip00001")
                                      #(edit! (atomic-ops/make-page-rename-op "Trip" "Tour")))))))


(deftest the-uid-of-a-property
  (testing "is that of the property with that name"
    (is (= (get-in (graph/block "plan00001") [:block/properties "status" :block/uid])
           (graph/property-uid "plan00001" "status")))
    (is (= (property! 4000 "trip00001" "when" "June")
           (graph/property-uid "trip00001" "when"))))
  (testing "is nil when it has none, and when there is no such block"
    (is (nil? (graph/property-uid "plan00001" "colour")))
    (is (nil? (graph/property-uid "plan00001" "stat")))
    (is (nil? (graph/property-uid "plan00001" "Status")))
    (is (nil? (graph/property-uid "coat00001" "status")))
    (is (nil? (graph/property-uid "gone00001" "status")))
    (is (nil? (graph/property-uid nil "status"))))
  (testing "updates a view when the property is added"
    (let [made (following #(graph/property-uid "coat00001" "color")
                          #(property! 4100 "coat00001" "color" "red"))]
      (is (= [nil (graph/property-uid "coat00001" "color")] made))
      (is (some? (second made)))))
  (testing "leaves a view still when the value changes"
    (is (still? #(graph/property-uid "plan00001" "status")
                #(property! 4200 "plan00001" "status" "done")))))


(deftest a-breadcrumb
  (testing "shows the title of a page"
    (is (= "Trip" (graph/breadcrumb "trip00001"))))
  (testing "shows the text of a block"
    (is (= "pack the [[Maps]]" (graph/breadcrumb "plan00001"))))
  (testing "shows the name of a property before its text"
    (is (= ": status - open" (graph/breadcrumb (graph/property-uid "plan00001" "status"))))
    (is (= ": note - " (graph/breadcrumb (property! 3900 "coat00001" "note" "")))))
  (testing "is empty when there is no such block"
    (is (= "" (graph/breadcrumb "gone00001")))
    (is (= "" (graph/breadcrumb nil))))
  (testing "updates a view when the text or title changes"
    (is (= ["coat" "parka"] (following #(graph/breadcrumb "coat00001") #(save! 4000 "coat00001" "parka"))))
    (is (= ["Diary" "Journal"] (following #(graph/breadcrumb "diary0001")
                                          #(edit! (atomic-ops/make-page-rename-op "Diary" "Journal")))))))


(defn- titled
  "The titles of the pages that `pages-matching` finds."
  [& args]
  (map :node/title (apply graph/pages-matching args)))


(deftest the-pages-that-match-a-text
  (page! 4000 "Zoo map" "zoo000001")
  (page! 4100 "A (map)?" "amap00001")
  (testing "are those with it in their title, ignoring case"
    (is (= #{"Maps" "Zoo map" "A (map)?"} (set (titled "MAP"))))
    (is (vector? (graph/pages-matching "map"))))
  (testing "match the text as it is, not as a pattern"
    (is (= ["A (map)?"] (titled "(map)?")))
    (is (= [] (titled "M.ps"))))
  (testing "each have their uid and title, and no more"
    (is (= [{:block/uid "maps00001" :node/title "Maps"}] (graph/pages-matching "maps"))))
  (testing "do not count the text of a block"
    (is (= [] (titled "socks"))))
  (testing "leave out the page with exactly the given title"
    (is (= #{"Zoo map" "A (map)?"} (set (titled "map" "Maps"))))
    (is (= #{"Maps" "Zoo map" "A (map)?"} (set (titled "map" "maps")))))
  (testing "come with the closest first"
    (page! 4150 "Roadmap" "road00001")
    (is (= ["Maps" "Zoo map" "A (map)?" "Roadmap"] (titled "map"))))
  (testing "are none for a blank text"
    (page! 4200 "Two  spaces" "twos00001")
    (is (vector? (graph/pages-matching "  ")))
    (is (= [] (graph/pages-matching "")))
    (is (= [] (graph/pages-matching "  ")))
    (is (= [] (graph/pages-matching nil))))
  (testing "are none when no title has it"
    (is (= [] (graph/pages-matching "nowhere"))))
  (testing "are 20 at most"
    (doseq [n (range 22)]
      (page! (+ 5000 n) (str "Note " (- 40 n)) (str "many000" n)))
    (is (= 20 (count (set (titled "note ")))))
    (is (= 20 (count (disj (set (titled "note " "Note 40")) "Note 40")))))
  (testing "update a view when a page is added"
    (is (= [0 1] (following #(count (graph/pages-matching "atlas")) #(page! 6000 "Atlas" "atlas0001")))))
  (testing "leave a view still when a text changes"
    (is (still? #(graph/pages-matching "map") #(save! 6100 "coat00001" "map")))))


(deftest the-pages-with-a-property
  (property! 4000 "trip00001" "status" "open")
  (property! 4100 "diary0001" "status" "done")
  (testing "are their titles, sorted"
    (is (= ["Diary" "Trip"] (graph/titles-with "status")))
    (is (vector? (graph/titles-with "status"))))
  (testing "are no blocks, though a block can have the property"
    (is (= [] (graph/titles-with ":entity/type"))))
  (testing "are none when nothing has it"
    (is (= [] (graph/titles-with "colour"))))
  (testing "update a view when a page gets it"
    (is (= [["Diary" "Trip"] ["Diary" "Maps" "Trip"]]
           (following #(graph/titles-with "status") #(property! 4200 "maps00001" "status" "new")))))
  (testing "leave a view still when the value changes"
    (is (still? #(graph/titles-with "status") #(property! 4300 "trip00001" "status" "done")))))
