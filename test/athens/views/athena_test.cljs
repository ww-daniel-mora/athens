(ns athens.views.athena-test
  (:require
    [athens.views.athena :as athena]
    [cljs.test           :refer [deftest is testing]]))


(defn- block
  [uid]
  #:block{:uid uid :string uid :page {:block/uid "p" :node/title "Page"} :open uid})


(deftest related-blocks
  (let [like (mapv (comp block str) (range 13))]
    (testing "are at most ten, the closest first"
      (is (= (map str (range 10))
             (map :block/uid (athena/related {:results [nil] :words-found? true :like like})))))
    (testing "leave out what the results have, and take the next ones"
      (is (= (map str [0 2 3 4 5 6 7 8 9 10])
             (map :block/uid (athena/related {:results [nil (block "1")] :words-found? true :like like})))))
    (testing "wait for the results that go above them"
      (is (empty? (athena/related {:results [nil] :like like}))))
    (testing "are none when nothing came"
      (is (empty? (athena/related {:results [nil] :words-found? true}))))))


(deftest what-enter-opens
  (let [page  (fn [title] {:block/uid title :node/title title})
        graph {:address "/g/abc/" :name "Green"}]
    (testing "is the closest page, and a new page is made from the row below the pages"
      (is (= [(page "Greenhouse") (page "Evergreen") nil graph]
             (athena/listed "green" nil [(page "Greenhouse") (page "Evergreen")] [graph]))))
    (testing "is a new page when no page matches"
      (is (= [nil graph] (athena/listed "green" nil [] [graph]))))
    (testing "is the page with that very title, which cannot be made again"
      (is (= [{:block/uid "g" :node/title "green"} (page "Greenhouse")]
             (athena/listed "green" "g" [(page "Greenhouse")] []))))))
