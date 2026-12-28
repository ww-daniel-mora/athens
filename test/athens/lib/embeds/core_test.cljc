(ns athens.lib.embeds.core-test
  (:require
    [athens.lib.embeds.core :as embeds]
    [clojure.test :refer [deftest is testing]]))


;; Uids as the app makes them.
(def tea "0a9f3c1e7")
(def milk "1b8e4d2f6")
(def cup "2c7d5e3a5")
(def kind "3d6c6f4b4")


(deftest the-uid-inside-an-embed
  (testing "is another one than the block's own"
    (is (string? (embeds/inside tea "5e1")))
    (is (not= tea (embeds/inside tea "5e1"))))
  (testing "is another one in each embed, and for each block"
    (is (not= (embeds/inside tea "5e1") (embeds/inside tea "6f2")))
    (is (not= (embeds/inside tea "5e1") (embeds/inside milk "5e1"))))
  (testing "is the same each time"
    (is (= (embeds/inside tea "5e1") (embeds/inside tea "5e1"))))
  (testing "is the block's own outside an embed"
    (is (= tea (embeds/inside tea nil)))
    (is (= tea (embeds/inside tea false))))
  (testing "is the same whichever uid the block is given by"
    (is (= (embeds/inside tea "6f2") (embeds/inside (embeds/inside tea "5e1") "6f2")))
    (is (= tea (embeds/inside (embeds/inside tea "5e1") nil))))
  (testing "is nil for nil"
    (is (nil? (embeds/inside nil "5e1")))
    (is (nil? (embeds/inside nil nil)))))


(deftest the-own-uid
  (testing "is read from a uid inside an embed"
    (doseq [uid   [tea "a" "uid with spaces" "8d0c2b9a-41f7-4c1e-9b0a-0123456789ab"]
            embed ["5e1" "7" true (random-uuid)]]
      (is (= uid (embeds/own-uid (embeds/inside uid embed))) (pr-str [uid embed]))))
  (testing "is the uid itself outside an embed"
    (is (= tea (embeds/own-uid tea)))
    (is (= "the-embed" (embeds/own-uid "the-embed")))
    (doseq [uid ["embed-1" "a-embed-" "-embed-b"]]
      (is (= uid (embeds/own-uid uid)))
      (is (nil? (embeds/embed-of uid)))))
  (testing "is nil for nil"
    (is (nil? (embeds/own-uid nil)))))


(deftest the-embed-of-a-uid
  (testing "is the one that the block is inside"
    (is (= "5e1" (embeds/embed-of (embeds/inside tea "5e1"))))
    (is (= "6f2" (embeds/embed-of (embeds/inside milk "6f2")))))
  (testing "is text, whatever the id was"
    (let [id (random-uuid)]
      (is (= (str id) (embeds/embed-of (embeds/inside tea id)))))
    (is (= "true" (embeds/embed-of (embeds/inside tea true)))))
  (testing "is nil for a block's own uid, and for nil"
    (is (nil? (embeds/embed-of tea)))
    (is (nil? (embeds/embed-of "the-embed")))
    (is (nil? (embeds/embed-of nil)))))


(defn- in-5e1
  [uid]
  (embeds/inside uid "5e1"))


(def block
  {:db/id            11
   :block/uid        tea
   :block/string     "tea"
   :block/refs       [{:db/id 99} {:block/uid "6c3" :block/string "elsewhere"}]
   :block/create     {:event/auth {:presence/id "ann"}}
   :block/children   (list {:block/uid      milk
                            :block/string   "milk"
                            :block/children [{:block/uid cup :block/string "cup"}
                                             {:block/uid "4e5" :block/string "spoon"}]}
                           {:block/uid "5f4" :block/string "sugar"})
   :block/properties {"kind" {:block/uid    kind
                              :block/key    {:node/title "kind"}
                              :block/string "green"}}})


(deftest all-of-a-block-inside-an-embed
  (let [shown (embeds/all-inside block "5e1")
        all   (fn [k]
                [(k shown)
                 (k (first (:block/children shown)))
                 (k (first (:block/children (first (:block/children shown)))))
                 (k (second (:block/children (first (:block/children shown)))))
                 (k (second (:block/children shown)))
                 (k (get (:block/properties shown) "kind"))])]
    (testing "gives the block and each block under it its uid for the embed"
      (is (= (map in-5e1 [tea milk cup "4e5" "5f4" kind]) (all :block/uid))))
    (testing "does so for a block at any place in it"
      (is (= [nil (in-5e1 "6c3")] (map :block/uid (:block/refs shown)))))
    (testing "keeps all else, and the order"
      (is (= ["tea" "milk" "cup" "spoon" "sugar" "green"] (all :block/string)))
      (is (= (dissoc block :block/uid :block/refs :block/children :block/properties)
             (dissoc shown :block/uid :block/refs :block/children :block/properties)))
      (is (= {:node/title "kind"} (:block/key (get (:block/properties shown) "kind"))))
      (is (= [milk "5f4"] (map (comp embeds/own-uid :block/uid) (:block/children shown)))))
    (testing "gives each its own uid outside an embed"
      (is (= block (embeds/all-inside shown nil) (embeds/all-inside block nil)))))
  (testing "is nil for no block"
    (is (nil? (embeds/all-inside nil "5e1")))))
