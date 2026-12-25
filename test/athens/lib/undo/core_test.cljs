(ns athens.lib.undo.core-test
  "What undo promises. Uses only its public functions."
  (:require
    [athens.lib.undo.core :as undo]
    [cljs.test            :refer-macros [deftest is testing]]))


(deftest a-new-history
  (let [db {}]
    (testing "has nothing to undo"
      (is (zero? (undo/count-undo db)))
      (is (nil? (undo/pop-undo db))))
    (testing "has nothing to redo"
      (is (zero? (undo/count-redo db)))
      (is (nil? (undo/pop-redo db))))
    (testing "has no recent undos"
      (is (= [] (undo/recent-undos db 8))))))


(deftest recording-an-edit
  (let [db (-> {}
               (undo/record-edit :edit-1 "first")
               (undo/record-edit :edit-2 "second"))]
    (testing "can be undone"
      (is (= 2 (undo/count-undo db))))
    (testing "undoes the newest first, with the value it was recorded with"
      (let [[value db'] (undo/pop-undo db)]
        (is (= "second" value))
        (is (= "first" (first (undo/pop-undo db'))))))
    (testing "nothing is undone when the undo list is used up"
      (let [[_ db'] (undo/pop-undo db)
            [_ db''] (undo/pop-undo db')]
        (is (nil? (undo/pop-undo db'')))))))


(deftest recording-an-edit-after-an-undo
  (let [db       (-> {}
                     (undo/record-edit :edit-1 "first")
                     (undo/record-edit :edit-2 "second"))
        [_ undone] (undo/pop-undo db)
        redone   (undo/push-redo undone :edit-2-undone "undo of second")
        new-edit (undo/record-edit redone :edit-3 "third")]
    (testing "forgets what was undone, so nothing can be redone"
      (is (= 1 (undo/count-redo redone)))
      (is (zero? (undo/count-redo new-edit))))
    (testing "keeps the edits that came before it for undo"
      (is (= 2 (undo/count-undo new-edit))))))


(deftest undoing-and-redoing
  (let [db                     (undo/record-edit {} :edit-1 "first")
        [value undone]         (undo/pop-undo db)
        redone                 (undo/push-redo undone :undo-1 "reversal of first")
        [redo-value after-redo] (undo/pop-redo redone)]
    (testing "an undone edit is taken off the undo list"
      (is (= "first" value))
      (is (zero? (undo/count-undo undone))))
    (testing "the reversal goes on the redo list"
      (is (= 1 (undo/count-redo redone))))
    (testing "redo gives back the reversal that was put there"
      (is (= "reversal of first" redo-value))
      (is (zero? (undo/count-redo after-redo))))))


(deftest recording-the-same-id-twice
  (let [db (-> {}
               (undo/push-undo :edit-1 "old")
               (undo/push-undo :edit-1 "new"))]
    (testing "counts it once"
      (is (= 1 (undo/count-undo db))))
    (testing "keeps the value recorded last"
      (is (= "new" (first (undo/pop-undo db)))))))


(deftest the-history-keeps-only-twenty
  (let [db (reduce (fn [db n] (undo/push-undo db n n)) {} (range 1 22))]
    (testing "holds 20 edits"
      (is (= 20 (undo/count-undo db))))
    (testing "drops the oldest, so the first edit can no longer be undone"
      (let [undone (loop [db db, acc []]
                     (if-let [[v db'] (undo/pop-undo db)]
                       (recur db' (conj acc v))
                       acc))]
        (is (= (vec (range 21 1 -1)) undone))))))


(deftest forgetting-an-edit
  (let [db (-> {}
               (undo/record-edit :edit-1 "first")
               (undo/record-edit :edit-2 "second")
               (undo/push-redo :undo-2 "reversal of second"))
        db' (undo/forget-edit db :edit-2)]
    (testing "takes it off the undo list"
      (is (= 1 (undo/count-undo db'))))
    (testing "and off the redo list when it is there"
      (is (zero? (undo/count-redo (undo/forget-edit db :undo-2)))))
    (testing "changes nothing for an id that is not there"
      (is (= 1 (undo/count-undo (undo/forget-edit db' :no-such-edit)))))))


(deftest resetting-the-history
  (let [db (-> {}
               (undo/record-edit :edit-1 "first")
               (undo/push-redo :undo-1 "reversal"))
        db' (undo/reset db)]
    (testing "empties the undo list"
      (is (zero? (undo/count-undo db'))))
    (testing "and the redo list"
      (is (zero? (undo/count-redo db'))))))


(deftest recent-undos-oldest-first
  (let [db (reduce (fn [db n] (undo/push-undo db n (str "edit " n))) {} [1 2 3])]
    (testing "gives the newest n values, oldest first"
      (is (= ["edit 2" "edit 3"] (undo/recent-undos db 2))))
    (testing "gives all of them when there are fewer than n"
      (is (= ["edit 1" "edit 2" "edit 3"] (undo/recent-undos db 8))))))
