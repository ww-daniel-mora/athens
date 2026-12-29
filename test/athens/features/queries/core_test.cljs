(ns athens.features.queries.core-test
  "What queries promise. Uses only the public functions of the library."
  (:require
    [athens.common-db                     :as common-db]
    [athens.common-events                 :as common-events]
    [athens.common-events.graph.atomic    :as atomic-ops]
    [athens.common-events.graph.ops       :as graph-ops]
    [athens.common-events.resolver.atomic :as resolver]
    [athens.db                            :as db]
    [athens.features.block-types.core     :as block-types]
    [athens.features.graph.core           :as graph]
    [athens.features.queries.core         :as queries]
    [athens.features.records.core         :as records]
    [athens.lib.embeds.core               :as embeds]
    [cljs.test                            :refer-macros [deftest is testing use-fixtures]]
    [datascript.core                      :as d]
    [re-frame.core                        :as rf]
    [re-frame.db                          :as rf-db]
    [reagent.core                         :as r]
    [reagent.ratom                        :as ratom]))


(def ^:private saved (atom nil))
(def ^:private flags (r/atom {}))


;; The types of the operations that were sent.
(def ^:private sent (atom []))


(defn- edit!
  [op]
  (resolver/resolve-transact! db/dsdb (-> (common-events/build-atomic-event op)
                                          (common-events/add-presence "Ada")
                                          (assoc :event/create-time 4000))))


(defn- property!
  [uid k value]
  (let [[property ops] (graph-ops/build-path @db/dsdb [:block/uid uid] [k])]
    (run! edit! ops)
    (edit! (graph-ops/build-block-save-op @db/dsdb property value))
    property))


(defn- block!
  [uid text]
  (edit! (atomic-ops/make-block-new-op uid {:page/title "Home" :relation :last}))
  (edit! (graph-ops/build-block-save-op @db/dsdb uid text)))


(defn- zine!
  [uid text rating genre]
  (block! uid text)
  (property! uid ":entity/type" "[[Zine]]")
  (property! uid "Rating" rating)
  (property! uid "Genre" genre))


(use-fixtures :each
  (let [restore (atom nil)]
    {:before (fn []
               (reset! saved [@db/dsdb @rf-db/app-db])
               (d/reset-conn! db/dsdb @(common-db/create-conn))
               (reset! rf-db/app-db {})
               (graph/follow!)
               (edit! (atomic-ops/make-page-new-op "Home" "home00001"))
               (edit! (atomic-ops/make-page-new-op "Rating" "rate00001"))
               (property! "rate00001" ":property/kind" "number")
               ;; Stored in another order than the one of their ratings.
               (zine! "mid000001" "middling" "5" "maps")
               (zine! "best00001" "the best" "9" "maps")
               (zine! "poor00001" "poor" "1" "birds")
               (block! "ask000001" "Good zines")
               (block! "other0001" "More zines")
               (reset! sent [])
               (reset! flags {:queries true})
               (reset! restore (rf/make-restore-fn))
               (rf/reg-sub-raw :feature-flags (fn [_ _] (ratom/make-reaction (fn [] @flags))))
               (rf/clear-subscription-cache!)
               (rf/reg-event-fx :resolve-transact-forward
                                (fn [_ [_ {:event/keys [op]}]]
                                  (swap! sent conj (:op/type (:op/trigger op)))
                                  (resolver/resolve-transact! db/dsdb {:event/id (random-uuid) :event/type :op/atomic :event/op op})
                                  nil)))
     :after  (fn []
               (@restore)
               (rf/clear-subscription-cache!)
               (graph/pause!)
               (graph/forget!)
               (graph/on-missing! (constantly false))
               (d/reset-conn! db/dsdb (first @saved))
               (reset! rf-db/app-db (second @saved)))}))


(defn- document
  [uid]
  (common-db/get-block-document @db/dsdb [:block/uid uid]))


(defn- settings
  [uid]
  (into {}
        (for [[k v] (:block/properties (document uid))]
          [k (:block/string v)])))


(defn- ask!
  "Makes `uid` a query for the zines, by rating, best first."
  [uid]
  (queries/make! uid)
  (property! uid "athens/query/select" "[[Zine]]")
  (property! uid "athens/query/sort/by" "Rating"))


(defn- condition!
  [where uid prop op value]
  (edit! (atomic-ops/make-block-new-op uid {:block/uid where :relation :last}))
  (property! uid "athens/query/where/prop" prop)
  (property! uid "athens/query/where/op" op)
  (property! uid "athens/query/where/value" value))


(defn- found
  [uid]
  (map #(get % ":block/uid") (:rows (queries/results uid))))


(deftest making-a-block-a-query
  (testing "gives it a table, newest first, before it returns, in one step"
    (queries/make! "ask000001")
    (is (= {":entity/type"                "[[athens/query]]"
            "athens/query/layout"         "table"
            "athens/query/sort/by"        ":create/time"
            "athens/query/sort/direction" "desc"}
           (settings "ask000001")))
    (is (= "Good zines" (:block/string (document "ask000001"))))
    (is (= [:query/convert] @sent)))
  (testing "does nothing when it is one"
    (property! "ask000001" "athens/query/layout" "board")
    (queries/make! "ask000001")
    (is (= "board" (get (settings "ask000001") "athens/query/layout")))
    (is (= [:query/convert] @sent)))
  (testing "turns a block of another type into a query"
    (queries/make! "best00001")
    (is (= "[[athens/query]]" (get (settings "best00001") ":entity/type")))
    (is (= [:query/convert :query/convert] @sent))))


(deftest making-a-query-of-a-block-in-an-embed
  (testing "makes the block a query"
    (queries/make! (embeds/inside "ask000001" "5e1"))
    (is (= "[[athens/query]]" (get (settings "ask000001") ":entity/type"))))
  (testing "does so in an embed inside an embed"
    (queries/make! (embeds/inside (embeds/inside "other0001" "5e1") "6f2"))
    (is (= "[[athens/query]]" (get (settings "other0001") ":entity/type"))))
  (testing "does nothing when it is one"
    (queries/make! (embeds/inside "ask000001" "5e1"))
    (is (= [:query/convert :query/convert] @sent))))


(deftest making-a-query-after-a-write-that-threw
  (testing "works"
    (with-redefs [rf/dispatch-sync (fn [_] (throw (js/Error. "broken")))]
      (is (thrown-with-msg? js/Error #"broken" (queries/make! "ask000001"))))
    (queries/make! "ask000001")
    (is (= [:query/convert] @sent))))


(deftest the-results-of-a-query
  (ask! "ask000001")
  (testing "are its rows, in its order"
    (is (= ["best00001" "mid000001" "poor00001"] (found "ask000001")))
    (is (= "the best" (get (first (:rows (queries/results "ask000001"))) ":block/string")))
    (is (nil? (:on-its-way (queries/results "ask000001"))))
    (property! "ask000001" "athens/query/sort/direction" "asc")
    (is (= ["poor00001" "mid000001" "best00001"] (found "ask000001"))))
  (testing "meet all of its conditions"
    (let [where (property! "ask000001" "athens/query/where" "")]
      (condition! where "cond00001" "Rating" ">" "2")
      (condition! where "cond00002" "Genre" "contains" "maps")
      (is (= ["mid000001" "best00001"] (found "ask000001")))
      (property! "cond00001" "athens/query/where/value" "7")
      (is (= ["best00001"] (found "ask000001")))))
  (testing "are an empty vector when nothing matches"
    (property! "cond00001" "athens/query/where/value" "20")
    (is (= [] (:rows (queries/results "ask000001")))))
  (testing "are followed by a view"
    (let [seen (atom nil)
          view (r/track! #(reset! seen (found "ask000001")))]
      (r/flush)
      (property! "cond00001" "athens/query/where/value" "0")
      (r/flush)
      (is (= ["mid000001" "best00001"] @seen))
      (r/dispose! view))))


(deftest the-results-of-a-query-in-a-part-of-the-graph
  (ask! "ask000001")
  (let [server @db/dsdb
        come!  (fn [records]
                 (d/transact! db/dsdb (records/tx @db/dsdb {:put records}))
                 (graph/told! @db/dsdb {:put records} {:put records}))]
    (d/reset-conn! db/dsdb common-db/empty-db)
    (graph/forget!)
    (graph/on-missing! (constantly true))
    (come! (records/pages server))
    (testing "wait for the query block itself"
      (is (= {:rows [] :on-its-way [:block "ask000001"]} (queries/results "ask000001"))))
    (testing "say that more is on its way"
      (let [query (common-db/get-block-document server [:block/uid "ask000001"])
            own   (cons "ask000001" (map :block/uid (vals (:block/properties query))))]
        (come! (map #(records/of server %) own)))
      (let [{:keys [rows on-its-way]} (queries/results "ask000001")]
        (is (= [] rows))
        (is (= [:blocks-with ":entity/type" "[[Zine]]"] on-its-way))
        (is (true? (apply graph/loading? on-its-way)))))))


(deftest the-pinned-queries
  (ask! "ask000001")
  (ask! "other0001")
  (testing "are none when nothing is pinned"
    (is (= [] (queries/pinned))))
  (testing "are each one that is pinned, and a view follows"
    (let [seen (atom nil)
          view (r/track! #(reset! seen (set (queries/pinned))))]
      (property! "ask000001" "athens/query/pinned" "true")
      (property! "other0001" "athens/query/pinned" "true")
      (r/flush)
      (is (= #{"ask000001" "other0001"} @seen))
      (property! "ask000001" "athens/query/pinned" "false")
      (r/flush)
      (is (= #{"other0001"} @seen))
      (r/dispose! view)))
  (testing "are all of them"
    (doseq [uid ["third0001" "fourth001" "fifth0001"]]
      (block! uid (str "Zines " uid))
      (ask! uid)
      (property! uid "athens/query/pinned" "true"))
    (property! "ask000001" "athens/query/pinned" "true")
    (is (= #{"ask000001" "other0001" "third0001" "fourth001" "fifth0001"} (set (queries/pinned))))
    (is (= 5 (count (queries/pinned))))))


(deftest a-pinned-block-that-is-no-query
  (ask! "ask000001")
  (property! "ask000001" "athens/query/pinned" "true")
  (property! "best00001" "athens/query/pinned" "true")
  (property! "other0001" ":entity/type" "[[athens/queryx]]")
  (property! "other0001" "athens/query/pinned" "true")
  (testing "does not count"
    (is (= ["ask000001"] (queries/pinned))))
  (testing "counts from when it is a query, and stops when it is none again, as a view follows"
    (let [seen (atom nil)
          view (r/track! #(reset! seen (set (queries/pinned))))]
      (property! "best00001" ":entity/type" "[[athens/query]]")
      (r/flush)
      (is (= #{"ask000001" "best00001"} @seen))
      (property! "ask000001" ":entity/type" "[[Zine]]")
      (r/flush)
      (is (= #{"best00001"} @seen))
      (r/dispose! view))))


(def menu-items
  "What the entry that the library adds to the menu draws."
  @#'queries/menu-items)


(defn- entries
  [uid]
  (->> (menu-items uid)
       (tree-seq coll? seq)
       (filter #(and (map? %) (:value %)))))


(defn- captions-of
  [uid]
  (map last (filter #(and (vector? %) (:value (nth % 2 nil)))
                    (tree-seq coll? seq (#'queries/menu-items uid)))))


(defn- click!
  [uid value]
  (let [on-click (:onClick (first (filter #(= value (:value %)) (entries uid))))]
    (is (some? on-click) value)
    (when on-click
      (with-redefs [rf/dispatch rf/dispatch-sync]
        (on-click)))))


(deftest what-is-a-query
  (ask! "ask000001")
  (is (true? (queries/query? "ask000001")))
  (is (false? (queries/query? "best00001")))
  (is (false? (queries/query? "nowhere01"))))


(deftest what-a-query-adds-to-the-menu-of-its-block
  (ask! "ask000001")
  (reset! sent [])
  (testing "is nothing for another block"
    (is (nil? (menu-items "best00001")))
    (is (nil? (menu-items "other0001"))))
  (testing "pins and unpins it"
    (is (= ["pin-query" "delete-query"] (map :value (entries "ask000001"))))
    (is (= ["Pin to sidebar" "Delete query"] (captions-of "ask000001")))
    (click! "ask000001" "pin-query")
    (is (= ["unpin-query" "delete-query"] (map :value (entries "ask000001"))))
    (is (= ["Unpin from sidebar" "Delete query"] (captions-of "ask000001")))
    (click! "ask000001" "unpin-query")
    (is (= [:query/pin :query/unpin] @sent)))
  (testing "does not delete a query with a block under it"
    (edit! (atomic-ops/make-block-new-op "under0001" {:block/uid "ask000001" :relation :last}))
    (is (= ["pin-query"] (map :value (entries "ask000001"))))))


(deftest deleting-a-query-from-its-menu
  (ask! "ask000001")
  (reset! sent [])
  (testing "removes the block"
    (click! "ask000001" "delete-query")
    (is (= [:query/menu-delete] @sent))
    (is (not (common-db/block-exists? @db/dsdb [:block/uid "ask000001"])))))


(deftest how-a-query-is-drawn
  (testing "is its own way while the switch is on"
    (is (= "[[athens/query]]" (:key (block-types/renderer-for "[[athens/query]]")))))
  (testing "names the settings that it shows itself"
    (let [shown (set (:slots (block-types/renderer-for "[[athens/query]]")))]
      (queries/make! "ask000001")
      (is (every? shown (keys (:block/properties (graph/block "ask000001")))))))
  (testing "is that of the plain block when it is off"
    (reset! flags {:queries false})
    (r/flush)
    (is (nil? (:key (block-types/renderer-for "[[athens/query]]"))))))


(def ^:private with-queries
  {:athens/persist {:settings {:feature-flags {:queries true}}}})


(def ^:private command @#'queries/command)


(deftest the-query-command
  (testing "comes after Todo"
    (is (= "Todo" (:after command))))
  (testing "is offered while queries are on"
    (is (= ["Query"] (map :caption ((:entries command) with-queries)))))
  (testing "is not offered while they are off"
    (is (empty? ((:entries command) {}))))
  (testing "makes the block a query"
    ((:run! command) {:uid "ask000001" :text ""} "Query")
    (is (= "[[athens/query]]" (get (settings "ask000001") ":entity/type")))))
