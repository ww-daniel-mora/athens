(ns athens.self-hosted.find
  "Finds blocks in the whole graph: by text, by what they link to, by when they were
  edited. `blocks` is all of it."
  (:require
    [athens.common-db        :as common-db]
    [athens.patterns         :as patterns]
    [athens.self-hosted.time :as time]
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


(defn- matching
  "The blocks that fit all that is asked for. Links are looked up, and only what is left
  of the graph after that is read."
  [db {:keys [text links-to links-to-block property mentions edited-from edited-before]}]
  (let [linked  (cond-> []
                  links-to       (conj (pointing-at db :block/refs [:node/title links-to]))
                  links-to-block (conj (pointing-at db :block/refs [:block/uid links-to-block]))
                  property       (conj (pointing-at db :block/key [:node/title property])))
        text    (some-> text string/lower-case)
        fits?   (every-pred
                  (fn [[_ string]] (or (nil? text) (string/includes? (string/lower-case string) text)))
                  (fn [[_ string]] (or (nil? mentions) (patterns/contains-unlinked? mentions string)))
                  (fn [[e _]] (or (nil? (or edited-from edited-before)) (edited-between? db edited-from edited-before e))))
        strings (if (seq linked)
                  (for [e     (first linked)
                        :when (every? #(contains? % e) (rest linked))
                        datom (d/datoms db :eavt e :block/string)]
                    datom)
                  (d/datoms db :aevt :block/string))]
    (into [] (comp (map (juxt :e :v)) (filter fits?) (map first)) strings)))


(defn- found
  "A block with where it is: its page, and the blocks that it is under."
  [db e]
  (let [{:block/keys [uid string]} (d/entity db e)
        above    (mapv #(d/entity db %) (common-db/get-parent-eids db [:block/uid uid]))
        page     (peek above)
        created  (created db e)]
    (when (:node/title page)
      {:block/uid     uid
       :block/string  string
       :block/created (when (pos? created) (time/text created))
       :block/page    #:page{:uid (:block/uid page) :title (:node/title page)}
       :block/path    (mapv (fn [block]
                              (let [property (-> block :block/key :node/title)]
                                (cond-> {:block/uid (:block/uid block) :block/string (or (:block/string block) "")}
                                  property (assoc :block/property property))))
                            (rseq (pop above)))})))


(defn newer
  "Compares two places: the newest block first, and by uid when they are as old."
  [[created-a uid-a] [created-b uid-b]]
  (let [by-time (compare created-b created-a)]
    (if (zero? by-time) (compare uid-a uid-b) by-time)))


(defn blocks
  "Up to `n` blocks that fit all that `filters` asks for, the newest first, from the
  start or after a place, which is `[created uid]`. Each has its `:place`.

  - `:text`: is in the block, in upper or lower case.
  - `:links-to`, `:links-to-block`: the title of a page, the uid of a block.
  - `:mentions`: a title that is in the block without a link.
  - `:property`: the block is the value of this property.
  - `:edited-from`, `:edited-before`: ms, for an edit in between."
  [db filters after n]
  (->> (matching db filters)
       (map (fn [e] [[(created db e) (common-db/v-by-ea db e :block/uid)] e]))
       (filter (fn [[place _]] (or (nil? after) (neg? (newer after place)))))
       (sort-by first newer)
       (sequence (comp (keep (fn [[place e]] (some-> (found db e) (assoc :place place))))
                       (take n)))))
