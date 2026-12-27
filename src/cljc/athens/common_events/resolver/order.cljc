(ns athens.common-events.resolver.order
  "The order of things in a list, such as the blocks of a page. Each has a key, a short
  text, and the list is sorted by it. Something new gets a key between those of its
  neighbours, so the others keep theirs."
  (:refer-clojure :exclude [get])
  (:require
    [clojure.core                    :as c]
    [logseq.clj-fractional-indexing :as fractional-indexing]))


(def ^:private longest-key
  "Keys get longer when much is put into the same gap, by one letter for about six
  things. Past this the whole list gets new ones."
  40)


(defn- index-of
  [v x]
  (let [n (.indexOf v x)]
    (if (= n -1)
      nil
      n)))


(defn get
  "Get position defined by relation to target in v."
  [v relation target]
  (let [n (when (and target (#{:before :after} relation))
            (index-of v target))]
    (cond
      (= relation :first)         (first v)
      (= relation :last)          (last v)
      (and n
           (= relation :before)
           (> n 0))               (nth v (dec n))
      (and n
           (= relation :after)
           (< n (dec (count v)))) (nth v (inc n)))))


(defn- least
  [ks]
  (when (seq ks) (reduce #(if (neg? (compare %2 %1)) %2 %1) ks)))


(defn- greatest
  [ks]
  (when (seq ks) (reduce #(if (pos? (compare %2 %1)) %2 %1) ks)))


(defn- gap
  "The keys that the new one goes between. Nil is the end of the list."
  [ks relation target]
  (case relation
    :last   [(greatest ks) nil]
    :before (if target [(greatest (filter #(neg? (compare % target)) ks)) target] [nil (least ks)])
    :after  (if target [target (least (filter #(pos? (compare % target)) ks))] [nil (least ks)])
    [nil (least ks)]))


(defn place
  "The keys to write to put `x` into a list: a map from thing to key, most often of `x`
  alone. `items` has the key of each thing in the list. `relation` is `:first`, `:last`,
  or `:before` or `:after` the thing `target`. When that is not in the list, `x` is put
  first."
  [items x relation target]
  (let [others  (dissoc items x)
        [low high] (gap (vals others) relation (c/get others target))
        k       (fractional-indexing/generate-key-between low high)]
    (if (<= (count k) longest-key)
      {x k}
      (let [sorted (map key (sort-by val (assoc others x k)))]
        (zipmap sorted (fractional-indexing/generate-n-keys-between nil nil (count sorted)))))))


(defn longest-rising
  "The most items that can stay when the others are taken out and `:index` is to go up
  from each to the next."
  [items]
  ;; For each length: the run of that length that ends lowest, its last item first.
  (let [runs (reduce (fn [runs {:keys [index] :as item}]
                       (let [n (loop [low 0 high (count runs)]
                                 (if (= low high)
                                   low
                                   (let [middle (quot (+ low high) 2)]
                                     (if (< (:index (first (runs middle))) index)
                                       (recur (inc middle) high)
                                       (recur low middle)))))]
                         (assoc runs n (conj (if (pos? n) (runs (dec n)) ()) item))))
                     []
                     items)]
    (peek runs)))
