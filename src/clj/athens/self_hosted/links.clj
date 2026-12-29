(ns athens.self-hosted.links
  "Which pages link to which: the map of the graph. `links` is all of it.

  A page links to another when a block on it does, however deep, also in a property."
  (:require
    [athens.common-db :as common-db]
    [datascript.core  :as d]))


(defn- page?
  [db e]
  (some? (common-db/v-by-ea db e :node/title)))


(defn- links-from
  "The pages that this page or block links to, each with the number of blocks that do.
  Links in the title of a page do not count."
  [db e]
  (frequencies (for [block (cond->> (common-db/eids-below db e) (not (page? db e)) (cons e))
                     ref   (d/datoms db :eavt block :block/refs)
                     :when (page? db (:v ref))]
                 (:v ref))))


(defn- pages-to
  "The pages that link to this page or block."
  [db e]
  ;; Blocks under one another share the way up, which is gone only once. A link in the title
  ;; of a page does not count.
  (loop [pages #{} seen #{} [e & more :as todo] (remove #(page? db %) (map :e (d/datoms db :avet :block/refs e)))]
    (cond
      (empty? todo) pages
      (seen e)      (recur pages seen more)
      :else         (let [parent (:db/id (common-db/child-of-or-property-of (d/entity db e)))]
                      (cond
                        parent       (recur pages (conj seen e) (cons parent more))
                        (page? db e) (recur (conj pages e) (conj seen e) more)
                        :else        (recur pages (conj seen e) more))))))


(defn near
  "The pages around the pages or blocks `centres`, entity ids, in any direction: a set for
  each distance up to `distance`, the first of which is the centres alone. Each page is in
  the nearest one."
  [db centres distance]
  (loop [rings [(set centres)] seen (set centres)]
    (if (or (< distance (count rings)) (empty? (peek rings)))
      rings
      (let [ring (into #{}
                       (comp (mapcat #(concat (keys (links-from db %)) (pages-to db %)))
                             (remove seen))
                       (peek rings))]
        (recur (conj rings ring) (into seen ring))))))


(defn links
  "Up to `n` links between pages, from the start or after a place, which is the uids
  `[from to]`. They are in the order of their places, which does not change when others
  come or go.

      {:link/from   {:page/uid .. :page/title ..}
       :link/to     {:page/uid .. :page/title ..}
       :link/blocks 2}                             ; so many blocks have the link

  With the titles of pages as `:near`, only those between those pages and the pages at most
  `:distance` links away from one of them, 1 when left out."
  [db {:keys [distance] titles :near} after n]
  (let [uid      #(common-db/v-by-ea db % :block/uid)
        page     (fn [e] #:page{:uid (uid e) :title (common-db/v-by-ea db e :node/title)})
        shown    (when titles
                   (into #{} cat (near db (map #(:db/id (d/entity db [:node/title %])) titles) (or distance 1))))
        [from _] after]
    (sequence
      (comp (mapcat (fn [[from-uid from]]
                      (for [[to-uid to blocks] (sort (for [[to blocks] (links-from db from)
                                                           :when (or (nil? shown) (shown to))]
                                                       [(uid to) to blocks]))
                            :when (or (nil? after) (pos? (compare [from-uid to-uid] after)))]
                        {:link/from (page from) :link/to (page to) :link/blocks blocks})))
            (take n))
      (->> (or shown (map :e (d/datoms db :aevt :node/title)))
           (map (juxt uid identity))
           sort
           (drop-while (fn [[from-uid _]] (and from (neg? (compare from-uid from)))))))))
