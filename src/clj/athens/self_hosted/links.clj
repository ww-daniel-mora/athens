(ns athens.self-hosted.links
  "Which pages link to which: the map of the graph. `links` is all of it.

  A page links to another when a block on it does, however deep, also in a property."
  (:require
    [athens.common-db :as common-db]
    [datascript.core  :as d]))


(defn- blocks-below
  "The entity ids of all that is under this one."
  [db e]
  (let [under (concat (map :v (d/datoms db :eavt e :block/children))
                      (map :e (d/datoms db :avet :block/property-of e)))]
    (concat under (mapcat #(blocks-below db %) under))))


(defn- page?
  [db e]
  (some? (common-db/v-by-ea db e :node/title)))


(defn- links-from
  "The pages that this page links to, each with the number of blocks that do."
  [db page]
  (frequencies (for [block (blocks-below db page)
                     ref   (d/datoms db :eavt block :block/refs)
                     :when (page? db (:v ref))]
                 (:v ref))))


(defn- pages-to
  "The pages that link to this one."
  [db page]
  (into #{}
        (keep (fn [ref]
                (let [top (:db/id (d/entity db (peek (common-db/get-parent-eids db (:e ref)))))]
                  (when (and top (page? db top)) top))))
        (d/datoms db :avet :block/refs page)))


(defn- pages-near
  "This page, and those that are at most `distance` links away from it, in any direction."
  [db page distance]
  (loop [near #{page} edge #{page} distance distance]
    (if (or (zero? distance) (empty? edge))
      near
      (let [next-to (into #{}
                          (comp (mapcat #(concat (keys (links-from db %)) (pages-to db %)))
                                (remove near))
                          edge)]
        (recur (into near next-to) next-to (dec distance))))))


(defn links
  "Up to `n` links between pages, from the start or after a place, which is the uids
  `[from to]`. They are in the order of their places, which does not change when others
  come or go.

      {:link/from   {:page/uid .. :page/title ..}
       :link/to     {:page/uid .. :page/title ..}
       :link/blocks 2}                             ; so many blocks have the link

  With the title of a page as `:near`, only those between that page and the pages at most
  `:distance` links away, 1 when left out."
  [db {:keys [near distance]} after n]
  (let [uid      #(common-db/v-by-ea db % :block/uid)
        page     (fn [e] #:page{:uid (uid e) :title (common-db/v-by-ea db e :node/title)})
        shown    (when near
                   (pages-near db (:db/id (d/entity db [:node/title near])) (or distance 1)))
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
