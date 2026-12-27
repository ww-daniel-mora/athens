(ns athens.self-hosted.find
  "Finds blocks in the whole graph: by text, by what they link to, by when they were
  edited. `blocks` is all of it."
  (:require
    [athens.common-db        :as common-db]
    [athens.patterns         :as patterns]
    [athens.self-hosted.items :as items]
    [clojure.string          :as string]
    [datascript.core         :as d]))


(defn- created
  "When a block was made, in ms. 0 when that is not known. It never changes."
  [db e]
  (or (-> (d/entity db e) :block/create :event/time :time/ts) 0))


(defn- edited-between?
  [db from before e]
  (some (fn [edit]
          (when-some [ts (-> edit :event/time :time/ts)]
            (and (or (nil? from) (<= from ts)) (or (nil? before) (< ts before)))))
        (:block/edits (d/entity db e))))


(defn- pointing-at
  "The things whose `attribute` is the thing that `lookup` finds."
  [db attribute lookup]
  (when-some [e (:db/id (d/entity db lookup))]
    (into #{} (map :e) (d/datoms db :avet attribute e))))


(defn matching
  "The entity ids of the blocks that fit all that `filters` asks for, see `blocks`. Links are looked up, and only what is left
  of the graph after that is read."
  [db {:keys [text links-to links-to-block property value mentions edited-from edited-before]}]
  (let [linked  (cond-> []
                  links-to       (conj (pointing-at db :block/refs [:node/title links-to]))
                  links-to-block (conj (pointing-at db :block/refs [:block/uid links-to-block]))
                  property       (conj (pointing-at db :block/key [:node/title property])))
        text    (some-> text string/lower-case)
        fits?   (every-pred
                  (fn [[_ string]] (or (nil? text) (string/includes? (string/lower-case string) text)))
                  (fn [[_ string]] (or (nil? value) (= string value)))
                  (fn [[_ string]] (or (nil? mentions) (patterns/contains-unlinked? mentions string)))
                  (fn [[e _]] (or (nil? (or edited-from edited-before)) (edited-between? db edited-from edited-before e))))
        strings (if (seq linked)
                  (for [e     (first linked)
                        :when (every? #(contains? % e) (rest linked))
                        datom (d/datoms db :eavt e :block/string)]
                    datom)
                  (d/datoms db :aevt :block/string))]
    (into [] (comp (map (juxt :e :v)) (filter fits?) (map first)) strings)))


(defn newer
  "Compares two places: the newest block first, and by uid when they are as old."
  [[created-a uid-a] [created-b uid-b]]
  (let [by-time (compare created-b created-a)]
    (if (zero? by-time) (compare uid-a uid-b) by-time)))


(defn- page-of
  [db e]
  (peek (common-db/get-parent-eids db e)))


;; Who asks for one part of a long answer asks for the next one soon. To find and sort all
;; of it again for each part took minutes for 40,000 blocks.
(def ^:private most-kept 4)
(defonce ^:private lately (atom ()))


(defn- sorted
  "`[place e]` of all blocks that fit, sorted by place."
  [db filters]
  (or (some (fn [kept] (when (and (identical? db (:db kept)) (= filters (:filters kept))) (:places kept))) @lately)
      (let [places (->> (matching db filters)
                        (map (fn [e] [[(created db e) (common-db/v-by-ea db e :block/uid)] e]))
                        (sort-by first newer)
                        vec)]
        ;; Of a graph from before the last change nothing is asked any more.
        (swap! lately #(take most-kept (cons {:db db :filters filters :places places}
                                             (filter (fn [kept] (identical? db (:db kept))) %))))
        places)))


(defn places
  "`[place e]` of up to `n` blocks that fit, as `blocks` finds them: the place and the
  entity id. Not of a block that is on no page."
  [db filters after n]
  (sequence (comp (drop-while (fn [[place _]] (and after (not (neg? (newer after place))))))
                  (filter (fn [[_ e]] (some->> (page-of db e) (d/entity db) :node/title)))
                  (take n))
            (sorted db filters)))


(defn blocks
  "Up to `n` blocks that fit all that `filters` asks for, the newest first, from the
  start or after a place, which is `[created uid]`. Each has its `:place`.

  - `:text`: is in the block, in upper or lower case.
  - `:links-to`, `:links-to-block`: the title of a page, the uid of a block.
  - `:mentions`: a title that is in the block without a link.
  - `:property`: the block is the value of this property.
  - `:value`: is all the text of the block.
  - `:edited-from`, `:edited-before`: ms, for an edit in between."
  [db filters after n]
  (for [[place e] (places db filters after n)]
    (assoc (items/block db e) :block/path (items/path db e) :place place)))
