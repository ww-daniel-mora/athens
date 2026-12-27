(ns athens.common-events.generators
  "Random graph edits, for tests of what must hold after any of them.

  A step is a few numbers. `op` turns it into an op on something that exists in
  the db at hand, so that most steps do something and a failing run shrinks."
  (:require
    [athens.common-events.graph.atomic :as atomic-ops]
    [clojure.test.check.generators     :as gen]
    [datascript.core                   :as d]))


(def step
  (gen/tuple (gen/frequency [[2 (gen/return :page/new)]
                             [1 (gen/return :page/rename)]
                             [1 (gen/return :page/merge)]
                             [1 (gen/return :page/remove)]
                             [8 (gen/return :block/new)]
                             [4 (gen/return :block/save)]
                             [5 (gen/return :block/move)]
                             [2 (gen/return :block/remove)]
                             [1 (gen/return :block/open)]
                             [1 (gen/return :shortcut/new)]
                             [1 (gen/return :shortcut/remove)]])
             gen/nat gen/nat gen/nat))


(defn- pick
  [coll n]
  (when (seq coll)
    (nth coll (mod n (count coll)))))


(defn- title
  [n]
  (nth ["Page 0" "a" "apple" "Page 3" "b"] (mod n 5)))


(defn- block-uids
  [db]
  (sort (d/q '[:find [?uid ...] :where [?b :block/uid ?uid] [?b :block/string]] db)))


(defn- position
  "Next to or under a block, on a page, or as a property of either."
  [db n k]
  (let [uid      (pick (block-uids db) n)
        relation (nth [:first :last :before :after {:page/title (title (inc k))}] (mod k 5))]
    (cond
      (and uid (odd? n))              {:block/uid uid :relation relation}
      (#{:before :after} relation)    {:page/title (title n) :relation :last}
      :else                           {:page/title (title n) :relation relation})))


(defn op
  [db [type a b c]]
  (let [uid (or (pick (block-uids db) a) "none")]
    (case type
      :page/new        (atomic-ops/make-page-new-op (title a))
      :page/rename     (atomic-ops/make-page-rename-op (title a) (title b))
      :page/merge      (atomic-ops/make-page-merge-op (title a) (title b))
      :page/remove     (atomic-ops/make-page-remove-op (title a))
      :block/new       (atomic-ops/make-block-new-op (str "block-" (mod a 12)) (position db b c))
      :block/save      (atomic-ops/make-block-save-op uid (str "text " b (nth [" [[" " #[[" " #"] (mod b 3)) (title b) (nth ["]]" "]]" ""] (mod b 3)) " ((block-" (mod c 12) "))"))
      :block/move      (atomic-ops/make-block-move-op uid (position db b c))
      :block/remove    (atomic-ops/make-block-remove-op uid)
      :block/open      (atomic-ops/make-block-open-op uid (odd? b))
      :shortcut/new    (atomic-ops/make-shortcut-new-op (title a))
      :shortcut/remove (atomic-ops/make-shortcut-remove-op (title a)))))


(defn reversed
  "Tx-data that undoes `datoms`."
  [datoms]
  (mapv (fn [[e a v _ added?]] [(if added? :db/retract :db/add) e a v])
        (reverse datoms)))


(defn- root
  "The page a block is on, or nil if following its parents leads to none."
  [db uid]
  (loop [block (d/entity db [:block/uid uid]), seen #{}]
    (cond
      (nil? block)              nil
      (seen (:db/id block))     nil
      (:node/title block)       (:node/title block)
      :else                     (recur (or (first (:block/_children block)) (:block/property-of block))
                                       (conj seen (:db/id block))))))


(defn well-formed?
  "Every block is on a page, and no two under one parent have the same place."
  [db]
  (and (every? #(root db %) (block-uids db))
       (every? (fn [parent]
                 (let [orders (sort (map :block/order (:block/children (d/entity db parent))))]
                   (and (every? string? orders) (or (empty? orders) (apply distinct? orders)))))
               (d/q '[:find [?p ...] :where [?p :block/children]] db))))


(defn content
  "What is in db, without entity ids, so that two dbs can be compared: every page
  with what is on it, and the number of facts of each kind, which gives away
  leftovers that are on no page."
  [db]
  (letfn [(node
            [e]
            {:uid        (:block/uid e)
             :title      (:node/title e)
             :string     (:block/string e)
             :open       (:block/open e)
             :shortcut   (:page/sidebar e)
             :refs       (set (map :block/uid (:block/refs e)))
             :author     (some-> e :block/create :event/user)
             :children   (mapv node (sort-by :block/order (:block/children e)))
             :properties (into {} (map (juxt (comp :node/title :block/key) node)) (:block/_property-of e))})]
    {:pages (into {} (map (fn [t] [t (node (d/entity db [:node/title t]))]))
                  (d/q '[:find [?t ...] :where [_ :node/title ?t]] db))
     :facts (frequencies (map :a (d/datoms db :eavt)))}))
