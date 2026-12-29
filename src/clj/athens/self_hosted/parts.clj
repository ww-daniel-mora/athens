(ns athens.self-hosted.parts
  "A part of the graph, for a client that does not have all of it. It asks the questions
  of the API's `GET /blocks`, and gets records in place of items.

  A client that has a part needs more than what it asked for: a block cannot be shown
  without what it is under, nor its text without the blocks that the text has in it. So
  those come along. Pages do not: a client has the records of all pages from the start."
  (:require
    [athens.common-db             :as common-db]
    [athens.features.records.core :as records]
    [athens.self-hosted.find      :as find]
    [athens.self-hosted.near      :as near]
    [datascript.core              :as d]
    [malli.core                   :as m]))


(def ^:private place-of-near? (m/validator near/place-schema))
(def ^:private place-of-find? (m/validator [:tuple nat-int? :string]))


(defn- page?
  [db e]
  (some? (common-db/v-by-ea db e :node/title)))


(defn- up-to
  "`:found`, the first `n` of these, and the place of the last one as `:next` when there
  are more."
  [n place e found]
  (let [asked (take n found)]
    {:found (mapv e asked)
     :next  (when (< n (count found)) (place (last asked)))}))


(defn- around
  [db {:keys [near] :as question} after n]
  (let [filters (dissoc question :near :distance :depth :order)]
    (if-some [centre (:db/id (d/entity db [:block/uid near]))]
      (up-to n #(near/place db %) :e
             (near/blocks db [centre]
                          (cond-> (select-keys question [:distance :depth :order])
                            (seq filters) (assoc :fits? (set (find/matching db filters))))
                          after (inc n)))
      {:found [] :next nil})))


(defn- with-all-under
  "A block or page with all that is under it, or nil when that is more than `n`."
  [db n e]
  (loop [found [e], next 0]
    (cond
      (< n (count found))   nil
      (< next (count found)) (recur (into found (common-db/right-under db (nth found next))) (inc next))
      :else                 found)))


(defn- anywhere
  "Those that fit, each with what is under it. The value of a property comes with the block
  that has the property. One that has more than `n` under it comes without: what is under
  that is asked for when someone opens it. An answer has about `n`, or less when that is
  where one ends."
  [db {:keys [property] :as question} after n]
  (let [whole (fn [e] (or (when property (:db/id (:block/property-of (d/entity db e)))) e))]
    (loop [found #{}, last-place nil, [[place e] & more] (find/places db question after (inc n))]
      (if (nil? e)
        {:found found :next nil}
        ;; What is under one that came already is there.
        (let [new (if (found (whole e))
                    [e]
                    (into [e] (or (with-all-under db n (whole e)) [(whole e)])))]
          (if (and last-place (< n (+ (count found) (count new))))
            {:found found :next last-place}
            (recur (into found new) place more)))))))


(defn- with-what-they-need
  "These blocks, those that their texts have in them, and all that those are under."
  [db blocks]
  (let [linked (for [e blocks, link (d/datoms db :eavt e :block/refs)] (:v link))
        above  (fn [e] (:db/id (common-db/child-of-or-property-of (d/entity db e))))
        new?   (fn [seen e] (and e (not (seen e)) (not (page? db e))))]
    ;; Blocks under one another share the way up, which is gone only once.
    (reduce (fn [seen e] (into seen (take-while #(new? seen %)) (iterate above e)))
            #{}
            (concat blocks linked))))


(defn uids
  "`:uids`, of the blocks that answer the question, up to `n` and what they need, and
  `:next`, the place to go on after, or nil at the end. Nil when `after` is no such place.

  `question` has the filters of `find/blocks`. With `:near`, the uid of a page or a
  block, it is about what is around that, and has the options of `near/blocks`. With
  `:uids` it asks for what has those uids and nothing else, for a client that had them
  before."
  [db question after n]
  (if-some [uids (:uids question)]
    {:uids uids :next nil}
    (let [[read place?] (if (:near question) [around place-of-near?] [anywhere place-of-find?])]
      (when (or (nil? after) (place? after))
        (let [{:keys [found next]} (read db question after n)]
          {:uids (into [] (keep #(common-db/v-by-ea db % :block/uid)) (with-what-they-need db found))
           :next next})))))


(defn records
  "The records of those of the uids that `db` has."
  [db uids]
  (into [] (keep #(records/of db %)) uids))
