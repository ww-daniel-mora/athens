(ns athens.self-hosted.find-test
  (:require
    [athens.common-db                     :as common-db]
    [athens.common-events                 :as common-events]
    [athens.common-events.graph.atomic    :as atomic-ops]
    [athens.common-events.resolver.atomic :as resolver]
    [athens.self-hosted.find              :as find]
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


(def ^:private db
  (apply graph
         (concat [(atomic-ops/make-page-new-op "C++ (book)")
                  (atomic-ops/make-page-new-op "Work")
                  (atomic-ops/make-page-new-op "Status")]
                 (block "a" {:page/title "Work" :relation :last} "Read [[C++ (book)]] now")
                 (block "b" {:block/uid "a" :relation :last} "c++ (book) is long")
                 (block "c" {:block/uid "b" :relation {:page/title "Status"}} "see ((a))")
                 (block "d" {:page/title "Work" :relation :last} "50% done?"))))


(defn- uids
  [filters]
  (map :block/uid (find/blocks db filters nil 10)))


(deftest finds-by
  (testing "text, whatever its case and signs, the newest first"
    (is (= ["b" "a"] (uids {:text "C++ (BOOK)"})))
    (is (= ["d"] (uids {:text "done?"})))
    (is (= [] (uids {:text "nothing"}))))
  (testing "a link to a page or a block"
    (is (= ["a"] (uids {:links-to "C++ (book)"})))
    (is (= ["c"] (uids {:links-to-block "a"})))
    (is (= [] (uids {:links-to "No such page"}))))
  (testing "a title without a link"
    (is (= ["b"] (uids {:mentions "C++ (book)"}))))
  (testing "a property"
    (is (= ["c"] (uids {:property "Status"}))))
  (testing "the time of an edit"
    (is (= ["a"] (uids {:edited-from 4000 :edited-before 6000}))))
  (testing "all of that together"
    (is (= ["a"] (uids {:links-to "C++ (book)" :text "read"})))
    (is (= [] (uids {:links-to "C++ (book)" :text "long"}))))
  (testing "nothing, which every block fits"
    (is (= ["d" "c" "b" "a"] (uids {})))))


(deftest says-where-a-block-is
  (is (= [{:block/uid         "c"
           :block/string      "see ((a))"
           :block/open        true
           :block/created     "1970-01-01T00:00:08Z"
           :block/edited      "1970-01-01T00:00:09Z"
           :block/page        #:page{:uid (common-db/get-page-uid db "Work") :title "Work"}
           :block/parent      "b"
           :block/property    "Status"
           :block/child-count 0
           :block/path        [#:block{:uid "a" :string "Read [[C++ (book)]] now"} #:block{:uid "b" :string "c++ (book) is long"}]
           :place             [8000 "c"]}]
         (find/blocks db {:text "see"} nil 10))))


(deftest says-which-property-leads-to-a-block
  (let [db (apply graph (concat [(atomic-ops/make-page-new-op "Work") (atomic-ops/make-page-new-op "Status")]
                                (block "a" {:page/title "Work" :relation :last} "top")
                                (block "b" {:block/uid "a" :relation {:page/title "Status"}} "value")
                                (block "c" {:block/uid "b" :relation :last} "below")))]
    (is (= [nil "Status"] (->> (find/blocks db {:text "below"} nil 1) first :block/path (map :block/property))))))


(deftest goes-on-after-a-place
  (let [[{:keys [place]}] (find/blocks db {} nil 1)]
    (is (= ["c" "b"] (map :block/uid (find/blocks db {} place 2))))))


(deftest finds-what-is-like-something
  (let [asked   (atom [])
        closest (fn [n]
                  (swap! asked conj n)
                  ;; As the ledger of the vectors gives them, of which one is gone.
                  [["b" 0.9] ["gone" 0.8] ["d" 0.5] ["c" 0.5] ["a" 0.3]])
        uids    (fn [filters after n] (map :block/uid (find/like db closest filters after n)))]
    (testing "the closest first, and by uid when they are as close"
      (is (= ["b" "c" "d" "a"] (uids {} nil 10)))
      (is (= [0.9 0.5] (map :block/score (find/like db closest {} nil 2)))))
    (testing "with the blocks that it is under"
      (is (= [["a"]] (map (comp #(map :block/uid %) :block/path) (find/like db closest {} nil 1)))))
    (testing "after a place, also when others are as close"
      (let [place (:place (last (find/like db closest {} nil 2)))]
        (is (= [0.5 "c"] place))
        (is (= ["d" "a"] (uids {} place 10)))))
    (testing "only those that fit the filters, however far down they are"
      (reset! asked [])
      (is (= ["c" "a"] (uids {:text "e" :edited-before 9500} nil 10)))
      (is (= [4] @asked) "asks for as many as there are blocks"))
    (testing "nothing, without asking, when nothing fits"
      (reset! asked [])
      (is (= [] (uids {:links-to "No such page"} nil 10)))
      (is (= [] @asked)))
    (testing "without a filter, not for more than 1000"
      (reset! asked [])
      (uids {:text nil} nil 10)
      (is (= [1000] @asked)))))
