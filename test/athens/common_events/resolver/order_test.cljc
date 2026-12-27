(ns athens.common-events.resolver.order-test
  (:refer-clojure :exclude [get])
  (:require
    [athens.common-events.resolver.order :as order]
    [clojure.test :as t]))


(t/deftest get
  (t/are [v x rel target] (= x (order/get v rel target))
    [:x 1 2 3] :x :first nil
    [1 2 3 :x] :x :last nil
    [:x 1 2 3] :x :before 1
    [1 :x 2 3] :x :after 1
    [1 :x 2 3] :x :before 2
    [1 2 :x 3] :x :after 2
    [1 2 :x 3] :x :before 3
    [1 2 3 :x] :x :after 3
    [1 2 3]   nil :after 4
    [1 2 3]   nil :before 4
    [1 2 3]   nil :after 3
    [1 2 3]   nil :before 1
    []        nil :first nil
    []        nil :last nil))


(defn- sorted
  [items]
  (mapv key (sort-by val items)))


(defn- filled
  "A list of `n` numbers, each put last."
  [n]
  (reduce (fn [items x] (merge items (order/place items x :last nil))) {} (range n)))


(t/deftest place
  (t/testing "puts something where it is asked to, and writes only its key"
    (t/are [after x relation target]
           (let [items (filled 3)
                 keys  (order/place items x relation target)]
             (and (= [x] (clojure.core/keys keys))
                  (= after (sorted (merge items keys)))))
      [:x 0 1 2] :x :first nil
      [0 1 2 :x] :x :last nil
      [:x 0 1 2] :x :before 0
      [0 :x 1 2] :x :after 0
      [0 1 :x 2] :x :before 2
      [0 1 2 :x] :x :after 2))
  (t/testing "moves what is there"
    (t/are [after x relation target]
           (= after (let [items (filled 3)] (sorted (merge items (order/place items x relation target)))))
      [2 0 1] 2 :first nil
      [1 2 0] 0 :last nil
      [0 2 1] 2 :before 1
      [1 0 2] 0 :after 1))
  (t/testing "starts a list"
    (t/is (= [:x] (sorted (order/place {} :x :last nil))))
    (t/is (= [:x] (sorted (order/place {} :x :first nil)))))
  (t/testing "puts it first when it is to be next to something that is not in the list"
    (t/is (= [:x 0 1 2] (sorted (merge (filled 3) (order/place (filled 3) :x :after :gone))))))
  (t/testing "keeps keys short, whatever is done in one place"
    (doseq [step [(fn [items n] (order/place items n :after 0))
                  (fn [items n] (order/place items n :before 1))
                  (fn [items n] (order/place items n :first nil))
                  (fn [items n] (order/place items n (if (even? n) :before :after) (dec n)))]]
      (let [many (reduce (fn [items n]
                           (let [keys (step items n)]
                             (when (< 1 (count keys))
                               (t/is (= (inc (count items)) (count keys)) "all of them or one"))
                             (merge items keys)))
                         (filled 2)
                         (range 2 500))]
        (t/is (apply distinct? (vals many)))
        (t/is (>= 40 (apply max (map count (vals many)))))))))


(t/deftest places-at-random
  (loop [n 0, items {}, model []]
    (when (< n 1500)
      (let [x        (rand-int 60)
            others   (filterv #(not= x %) model)
            target   (when (seq others) (rand-nth others))
            relation (if target (rand-nth [:first :last :before :after :after :after]) :last)
            at       (case relation
                       :first  0
                       :last   (count others)
                       :before (.indexOf others target)
                       :after  (inc (.indexOf others target)))
            model'   (into (conj (subvec others 0 at) x) (subvec others at))
            items'   (merge items (order/place items x relation target))]
        (if (= model' (sorted items'))
          (recur (inc n) items' model')
          (t/is (= model' (sorted items')) (pr-str items x relation target)))))))
