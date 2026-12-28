(ns athens.features.own-edits.core-test
  (:require
    [athens.common-db                     :as common-db]
    [athens.common-events                 :as common-events]
    [athens.common-events.graph.atomic    :as atomic-ops]
    [athens.common-events.resolver.atomic :as resolver]
    [athens.features.own-edits.core       :as own-edits]
    [athens.features.records.core         :as records]
    [clojure.test                         :refer [deftest is testing]]
    [datascript.core                      :as d]))


(defn- all
  "Takes all of a change."
  [_ change]
  change)


(defn- event
  [op]
  (common-events/build-atomic-event op))


(def ^:private start
  (reduce (fn [db op] (:db (resolver/apply-event db (event op))))
          common-db/empty-db
          [(atomic-ops/make-page-new-op "Page")
           (atomic-ops/make-block-new-op "a" {:page/title "Page" :relation :last})
           (atomic-ops/make-block-new-op "b" {:page/title "Page" :relation :last})]))


(defn- save
  [uid text]
  (event (atomic-ops/make-block-save-op uid text)))


(defn- accepted
  "The graph of the server after an event, and what it says of it."
  [db {:event/keys [id] :as event}]
  (let [{after :db :keys [tx-data]} (resolver/apply-event db event)]
    [after (assoc (records/changed db after tx-data) :id id)]))


(defn- text
  [conn uid]
  (common-db/get-block-string @conn uid))


(defn- made
  "A client that made these edits."
  [& events]
  (let [conn (d/conn-from-db start)]
    [conn (reduce #(own-edits/make! %1 conn %2) own-edits/none events)]))


(deftest an-edit-shows-at-once
  (let [mine         (save "a" "mine")
        [conn edits] (made mine)]
    (is (= "mine" (text conn "a")))
    (is (= [mine] (own-edits/events edits)))
    (is (= mine (own-edits/find edits (:event/id mine))))
    (is (nil? (own-edits/find edits (random-uuid))))
    (is (= [[start mine]] (own-edits/with-graph-before edits)))
    (is (= start (own-edits/server-graph edits @conn)))
    (is (= start (own-edits/server-graph own-edits/none start)))
    (testing "and one that cannot be made changes nothing"
      (is (thrown? #?(:clj Exception :cljs :default) (own-edits/make! edits conn (save "no such block" "x"))))
      (is (= "mine" (text conn "a"))))))


(deftest edits-from-before-go-on-the-graph-that-comes
  (let [mine  (save "a" "mine")
        conn  (d/conn-from-db start)
        edits (own-edits/unmade [mine])]
    (is (= [mine] (own-edits/events edits)))
    (is (= "mine" (do (own-edits/make-again! edits conn) (text conn "a"))))))


(deftest a-change-of-someone-else-goes-under-mine
  (let [mine          (save "a" "mine")
        [conn edits]  (made mine)
        [now change]  (accepted start (save "a" "theirs"))
        edits         (own-edits/receive! edits conn change all)
        [then answer] (accepted now mine)]
    (is (= "mine" (text conn "a")))
    (is (= "theirs" (common-db/get-block-string (ffirst (own-edits/with-graph-before edits)) "a")) "it was there before my edit")
    (testing "and with the answer both have the same"
      (is (= [] (own-edits/receive! edits conn answer all)))
      (is (= (records/all then) (records/all @conn))))))


(deftest the-answer-to-my-own-edit-touches-nothing
  (let [[one two]    [(save "a" "one") (save "a" "two")]
        [conn edits] (made one two)
        shown        @conn
        [now answer] (accepted start one)
        edits        (own-edits/receive! edits conn answer all)]
    (is (identical? shown @conn))
    (is (= [two] (own-edits/events edits)))
    (testing "unless the server made something else of it"
      (let [[_ answer] (accepted now two)]
        (own-edits/receive! edits conn (assoc-in answer [:put 0 :block/string] "other") all)
        (is (= "other" (text conn "a")))))))


(deftest the-answer-says-that-the-server-had-it-already
  (testing "and someone else's text in it was left out here"
    (let [again        (event (atomic-ops/make-block-new-op "new" {:page/title "Page" :relation :last}))
          theirs       (reduce (fn [db event] (first (accepted db event))) start [again (save "new" "theirs")])
          [conn edits] (made again)
          [_ answer]   (accepted theirs again)
          edits        (own-edits/receive! edits conn answer all)]
      (is (= [] edits))
      (is (nil? (records/of @conn "new")) "so that it is seen to be missing, and asked for"))))


(deftest a-refused-edit-goes-away
  (let [[one two]    [(save "a" "one") (save "b" "two")]
        [conn edits] (made one two)
        edits        (own-edits/forget! edits conn (:event/id one))]
    (is (= ["" "two"] [(text conn "a") (text conn "b")]))
    (is (= [two] (own-edits/events edits)))
    (is (= edits (own-edits/forget! edits conn (random-uuid))) "one that is not here changes nothing")))


(deftest edits-are-made-again-on-another-graph
  (let [[a b]        [(save "a" "mine") (save "b" "lost")]
        [conn edits] (made a b)]
    (d/reset-conn! conn (first (accepted start (event (atomic-ops/make-block-remove-op "b")))))
    (let [edits (own-edits/make-again! edits conn)]
      (is (= "mine" (text conn "a")))
      (is (nil? (text conn "b")) "one that cannot be made has no effect")
      (is (= [a b] (own-edits/events edits)) "and waits for its answer")
      (testing "and it can be forgotten"
        (own-edits/forget! edits conn (:event/id b))
        (is (= "mine" (text conn "a")))))))


(deftest what-is-taken-of-the-answer-to-my-own-edit
  (let [mine         (save "a" "mine")
        [conn edits] (made mine (event (atomic-ops/make-block-remove-op "b")))
        asked        (atom nil)]
    (own-edits/receive! edits conn (second (accepted start mine)) (fn [db change] (reset! asked db) change))
    (is (some? (common-db/get-block @asked [:block/uid "b"]))
        "is worked out from the graph of the server, without my later edits")))


(deftest what-goes-with-my-own-edit-and-was-never-here
  (let [db     (reduce (fn [db op] (:db (resolver/apply-event db (event op))))
                       start
                       [(atomic-ops/make-block-new-op "x" {:block/uid "a" :relation :last})
                        (atomic-ops/make-block-new-op "y" {:block/uid "a" :relation :last})
                        (atomic-ops/make-block-save-op "x" "see ((y))")])
        ;; It has only the uid of `y`, as `x` names it.
        conn   (d/conn-from-db (records/graph (remove #(= "y" (:block/uid %)) (records/all db))))
        mine   (event (atomic-ops/make-block-remove-op "a"))
        edits  (own-edits/make! own-edits/none conn mine)
        change (second (accepted db mine))]
    (is (some #{"y"} (:remove change)))
    (is (= [] (own-edits/receive! edits conn change all)))
    (is (nil? (d/entity @conn [:block/uid "y"])) "goes, uid and all")))
