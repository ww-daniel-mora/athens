(ns athens.self-hosted.parts-test
  (:require
    [athens.common-db                     :as common-db]
    [athens.common-events                 :as common-events]
    [athens.common-events.graph.atomic    :as atomic-ops]
    [athens.common-events.resolver.atomic :as resolver]
    [athens.self-hosted.parts             :as parts]
    [clojure.test                         :refer [deftest is testing]]))


(defn- graph
  "The graph after these operations, each a second after the one before."
  [& ops]
  (reduce (fn [db [i op]]
            (:db (resolver/apply-event db (assoc (common-events/build-atomic-event op) :event/create-time (* 1000 (inc i))))))
          common-db/empty-db
          (map-indexed vector ops)))


(defn- block
  [uid position string]
  [(atomic-ops/make-block-new-op uid position) (atomic-ops/make-block-save-op uid string)])


;; Work          Home
;;   a             x  "about ((c))"
;;     b [[Home]]    y
;;       c
;;       d [Status]
;;   e
(def ^:private db
  (apply graph
         (concat (map atomic-ops/make-page-new-op ["Work" "Home" "Status"])
                 (block "a" {:page/title "Work" :relation :last} "top")
                 (block "b" {:block/uid "a" :relation :last} "at [[Home]]")
                 (block "c" {:block/uid "b" :relation :last} "deep")
                 (block "d" {:block/uid "b" :relation {:page/title "Status"}} "done")
                 (block "e" {:page/title "Work" :relation :last} "other")
                 (block "x" {:page/title "Home" :relation :last} "about ((c))")
                 (block "y" {:block/uid "x" :relation :last} "under"))))


(def ^:private page-uid (partial common-db/get-page-uid db))


(defn- all
  "What all parts of the answer have between them, asked for `n` at a time."
  [question n]
  (loop [found #{} after nil asked 0]
    (assert (< asked 20))
    (let [{:keys [uids next]} (parts/uids db question after n)
          found               (into found uids)]
      (if next (recur found next (inc asked)) found))))


(deftest has-what-is-asked-for-and-what-that-needs
  (doseq [n [1 2 100]]
    (testing (str n " at a time")
      (testing "a page"
        (is (= #{"a" "b" "c" "d" "e"} (all {:near (page-uid "Work")} n))))
      (testing "a page with a block of another one in a text: that block, and what it is under"
        (is (= #{"x" "y" "a" "b" "c"} (all {:near (page-uid "Home")} n))))
      (testing "a block: what it is under too, and not what is beside that"
        (is (= #{"a" "b" "c" "d"} (all {:near "b"} n))))
      (testing "the pages around a page"
        (is (= #{"a" "b" "c" "d" "e" "x" "y"} (all {:near (page-uid "Home") :distance 1} n))))
      (testing "the blocks that link to a page, with all under them"
        (is (= #{"a" "b" "c" "d"} (all {:links-to "Home"} n))))
      (testing "what has a property, with all under it"
        (is (= #{"a" "b" "c" "d"} (all {:property "Status"} n)))
        (is (= #{"a" "b" "c" "d"} (all {:property "Status" :value "done"} n)))
        (is (= #{} (all {:property "Status" :value "don"} n))))
      (testing "only so many levels"
        (is (= #{"a" "e"} (all {:near (page-uid "Work") :depth 1} n)))))))


(deftest has-what-a-client-had-before
  (is (= ["b" (page-uid "Work")] (map #(or (:block/uid %) (:page/uid %))
                                      (parts/records db (:uids (parts/uids db {:uids ["b" "gone" (page-uid "Work")]} nil 1)))))))


(deftest is-empty-without-anything-to-find
  (is (= {:uids [] :next nil} (parts/uids db {:near "nothing"} nil 10)))
  (is (= {:uids [] :next nil} (parts/uids db {:links-to "Nothing"} nil 10))))


(deftest refuses-a-place-of-another-question
  (let [{:keys [next]} (parts/uids db {:near (page-uid "Work")} nil 1)]
    (is (some? next))
    (is (nil? (parts/uids db {:links-to "Home"} next 1)))))


(deftest leaves-out-what-is-gone
  (is (= ["a"] (map :block/uid (parts/records db ["a" "gone"])))))
