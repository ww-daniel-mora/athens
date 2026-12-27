(ns athens.lib.undo.core-test
  "What undo promises. Uses only its public functions."
  (:require
    [athens.lib.undo.core :as undo]
    [cljs.test            :refer-macros [deftest is testing]]))


(defn- id-of
  "An id shaped like the ones the app makes. Ids are pushed in the order n
  falls, so a list that sorted its ids would not keep the order they came in."
  [n]
  (str "6e1f0b2a-9c3d-4f5e-8a7b-" (.padStart (str n) 12 "0")))


(defn- edit
  [n]
  (str "edit " n))


(defn- pop-all
  "Pops until nothing is left, and gives the values in the order they came off.
  Stops after 30 pops, so a pop that never runs out fails the test instead of hanging it."
  [db pop]
  (loop [db db, acc [], left 30]
    (if-let [[value db'] (when (pos? left) (pop db))]
      (recur db' (conj acc value) (dec left))
      acc)))


(deftest a-new-history
  (testing "has nothing to undo"
    (is (zero? (undo/count-undo {})))
    (is (nil? (undo/pop-undo {}))))
  (testing "has nothing to redo"
    (is (zero? (undo/count-redo {})))
    (is (nil? (undo/pop-redo {}))))
  (testing "has no recent undos"
    (is (= [] (undo/recent-undos {} 8))))
  (testing "forgetting an edit changes nothing"
    (is (= {} (undo/forget-edit {} (id-of 1))))))


(deftest recording-an-edit
  (let [db (-> {}
               (undo/record-edit (id-of 1) "first")
               (undo/record-edit (id-of 2) "second"))
        [value db'] (undo/pop-undo db)
        [value' db''] (undo/pop-undo db')]
    (testing "adds each edit to the undo list"
      (is (= 2 (undo/count-undo db))))
    (testing "undoes the newest first"
      (is (= "second" value)))
    (testing "and then the one before it, with the value it was recorded with"
      (is (= "first" value')))
    (testing "and then nothing, when the last one is undone"
      (is (zero? (undo/count-undo db'')))
      (is (nil? (undo/pop-undo db''))))))


(deftest recording-an-edit-clears-the-redo-list
  (let [db  (-> {}
                (undo/record-edit (id-of 1) "first")
                (undo/push-redo (id-of 2) "undo of first")
                (undo/push-redo (id-of 3) "undo of second"))
        db' (undo/record-edit db (id-of 4) "third")]
    (testing "empties the redo list, both entries"
      (is (zero? (undo/count-redo db')))
      (is (nil? (undo/pop-redo db'))))
    (testing "and adds the edit to the undo list"
      (is (= 2 (undo/count-undo db'))))))


(deftest recording-an-edit-keeps-the-twenty-newest
  (let [db (reduce (fn [db n] (undo/record-edit db (id-of n) (edit n))) {} (range 22 0 -1))]
    (testing "holds 20 edits, from an empty history"
      (is (= 20 (undo/count-undo db))))
    (testing "drops the two oldest, and undoes the rest newest first"
      (is (= (mapv edit (range 1 21)) (pop-all db undo/pop-undo))))))


(deftest pushing-an-id-already-there-keeps-its-place
  (let [db (-> {}
               (undo/push-undo (id-of 1) "a")
               (undo/push-undo (id-of 2) "b")
               (undo/push-undo (id-of 1) "a again"))]
    (testing "counts the id once"
      (is (= 2 (undo/count-undo db))))
    (testing "so the other id is still the newest to undo"
      (is (= "b" (first (undo/pop-undo db)))))
    (testing "and the id that was pushed again takes the new value"
      (is (= ["b" "a again"] (pop-all db undo/pop-undo))))
    (testing "record-edit keeps the place the same way"
      (let [db' (-> {}
                    (undo/record-edit (id-of 1) "a")
                    (undo/record-edit (id-of 2) "b")
                    (undo/record-edit (id-of 1) "a again"))]
        (is (= 2 (undo/count-undo db')))
        (is (= ["b" "a again"] (pop-all db' undo/pop-undo)))))
    (testing "push-redo keeps the place the same way"
      (let [db' (-> {}
                    (undo/push-redo (id-of 1) "a")
                    (undo/push-redo (id-of 2) "b")
                    (undo/push-redo (id-of 1) "a again"))]
        (is (= 2 (undo/count-redo db')))
        (is (= ["b" "a again"] (pop-all db' undo/pop-redo)))))))


(deftest repeating-an-id-on-a-full-list-drops-nothing
  (let [full (reduce (fn [db n] (undo/push-undo db (id-of n) (edit n))) {} (range 1 21))
        db   (undo/push-undo full (id-of 1) "edit 1 again")]
    (testing "keeps all 20"
      (is (= 20 (undo/count-undo db))))
    (testing "and the one that was repeated keeps its place, the oldest"
      (is (= (conj (mapv edit (range 20 1 -1)) "edit 1 again")
             (pop-all db undo/pop-undo))))))


(deftest pushing-an-undo-leaves-the-redo-list-alone
  (let [db (-> {}
               (undo/push-redo (id-of 1) "r1")
               (undo/push-redo (id-of 2) "r2")
               (undo/push-undo (id-of 3) "u1"))]
    (testing "the redo list keeps both entries"
      (is (= 2 (undo/count-redo db))))
    (testing "and still gives the newest first"
      (is (= ["r2" "r1"] (pop-all db undo/pop-redo))))
    (testing "and the undo list gets the edit"
      (is (= 1 (undo/count-undo db))))))


(deftest redo-takes-the-newest-first
  (let [db (-> {}
               (undo/push-redo (id-of 1) "r1")
               (undo/push-redo (id-of 2) "r2"))]
    (testing "gives the newest first, then the one before it"
      (is (= ["r2" "r1"] (pop-all db undo/pop-redo))))
    (testing "and counts both before they are taken"
      (is (= 2 (undo/count-redo db))))))


(deftest redo-keeps-the-twenty-newest
  (let [db (reduce (fn [db n] (undo/push-redo db (id-of n) (edit n))) {} (range 22 0 -1))]
    (testing "holds 20 edits, from an empty history"
      (is (= 20 (undo/count-redo db))))
    (testing "drops the two oldest, and redoes the rest newest first"
      (is (= (mapv edit (range 1 21)) (pop-all db undo/pop-redo))))))


(deftest forgetting-an-edit
  (let [db (-> {}
               (undo/record-edit (id-of 1) "first")
               (undo/record-edit (id-of 2) "second")
               (undo/push-redo (id-of 1) "undo of first")
               (undo/push-redo (id-of 3) "undo of third"))]
    (testing "takes an id out of both lists"
      (let [db' (undo/forget-edit db (id-of 1))]
        (is (= ["second"] (pop-all db' undo/pop-undo)))
        (is (= ["undo of third"] (pop-all db' undo/pop-redo)))))
    (testing "an id only in the undo list leaves the redo list alone"
      (let [db' (undo/forget-edit db (id-of 2))]
        (is (= ["first"] (pop-all db' undo/pop-undo)))
        (is (= ["undo of third" "undo of first"] (pop-all db' undo/pop-redo)))))
    (testing "an id only in the redo list leaves the undo list alone"
      (let [db' (undo/forget-edit db (id-of 3))]
        (is (= ["second" "first"] (pop-all db' undo/pop-undo)))
        (is (= ["undo of first"] (pop-all db' undo/pop-redo)))))
    (testing "an id in neither list changes nothing"
      (let [db' (undo/forget-edit db (id-of 9))]
        (is (= 2 (undo/count-undo db')))
        (is (= 2 (undo/count-redo db')))))))


(deftest giving-an-edit-another-value
  (let [db (-> {}
               (undo/record-edit (id-of 1) "first")
               (undo/record-edit (id-of 2) "second")
               (undo/push-redo (id-of 3) "undo of third"))]
    (testing "leaves it where it is in the undo list"
      (is (= ["second" "other"] (pop-all (undo/update-edit db (id-of 1) "other") undo/pop-undo))))
    (testing "works in the redo list"
      (is (= ["other"] (pop-all (undo/update-edit db (id-of 3) "other") undo/pop-redo))))
    (testing "changes nothing when neither list has it"
      (is (= db (undo/update-edit db (id-of 9) "other")))
      (is (= {} (undo/update-edit {} (id-of 9) "other"))))))


(deftest resetting-the-history
  (let [db  (-> {}
                (undo/record-edit (id-of 1) "first")
                (undo/push-redo (id-of 2) "undo of first"))
        db' (undo/reset db)]
    (testing "empties the undo list"
      (is (zero? (undo/count-undo db')))
      (is (nil? (undo/pop-undo db'))))
    (testing "and the redo list"
      (is (zero? (undo/count-redo db')))
      (is (nil? (undo/pop-redo db'))))))


(deftest recent-undos-oldest-first
  (let [db  (reduce (fn [db n] (undo/push-undo db (id-of n) (edit n))) {} (range 22 0 -1))
        few (reduce (fn [db n] (undo/push-undo db (id-of n) (edit n))) {} (range 3 0 -1))]
    (testing "gives the newest n values, oldest first"
      (is (= [(edit 2) (edit 1)] (undo/recent-undos db 2))))
    (testing "gives all of them when there are fewer than n"
      (is (= (mapv edit (range 3 0 -1)) (undo/recent-undos few 8))))
    (testing "from a history of more than 8 edits, it keeps the order they were made in"
      (is (= (mapv edit (range 8 0 -1)) (undo/recent-undos db 8))))))


(deftest everything-else-in-the-db
  (let [db       (-> {:someone-elses "data"}
                     (undo/record-edit (id-of 1) "u1")
                     (undo/push-redo (id-of 2) "r1"))
        after    {"reset"       (undo/reset db)
                  "record-edit" (undo/record-edit db (id-of 3) "x")
                  "push-undo"   (undo/push-undo db (id-of 3) "x")
                  "push-redo"   (undo/push-redo db (id-of 3) "x")
                  "pop-undo"    (second (undo/pop-undo db))
                  "pop-redo"    (second (undo/pop-redo db))
                  "forget-edit" (undo/forget-edit db (id-of 1))
                  "update-edit" (undo/update-edit db (id-of 1) "x")}]
    (doseq [[function db'] after]
      (testing (str "is left alone by " function)
        (is (= "data" (:someone-elses db')))))
    (testing "includes the undo list, for push-redo and pop-redo"
      (is (= ["u1"] (pop-all (after "push-redo") undo/pop-undo)))
      (is (= ["u1"] (pop-all (after "pop-redo") undo/pop-undo))))
    (testing "includes the redo list, for pop-undo"
      (is (= ["r1"] (pop-all (after "pop-undo") undo/pop-redo))))))
