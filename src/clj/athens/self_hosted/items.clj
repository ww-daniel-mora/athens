(ns athens.self-hosted.items
  "A page or a block on its own, as the API gives it wherever it appears. What is under
  it is not there, only how much: `near` finds that."
  (:require
    [athens.common-db        :as common-db]
    [athens.self-hosted.time :as time]
    [datascript.core         :as d]))


(defn- known-time
  [event]
  (some-> event :event/time :time/ts time/text))


(defn- last-time
  [events]
  (some->> (seq (keep (comp :time/ts :event/time) events)) (apply max) time/text))


(defn- held-count
  "How many blocks are right under it, those that are the value of a property too."
  [db e]
  (+ (count (d/datoms db :eavt e :block/children))
     (count (d/datoms db :avet :block/property-of e))))


(defn link-count
  "How many blocks link to the page or block with this entity id."
  [db e]
  (count (d/datoms db :avet :block/refs e)))


(defn page
  "The page with this entity id."
  [db e]
  (let [{:block/keys [uid create edits] :node/keys [title]} (d/entity db e)]
    #:page{:uid         uid
           :title       title
           :created-at  (known-time create)
           :edited-at   (last-time edits)
           :link-count  (link-count db e)
           :child-count (held-count db e)}))


(defn- property
  [block]
  (-> block :block/key :node/title))


(defn block
  "The block with this entity id. Nil when it is on no page."
  ([db e]
   (block db e (peek (common-db/get-parent-eids db e))))
  ([db e page]
   (when-some [title (some->> page (d/entity db) :node/title)]
     (let [{:block/keys [uid string open create edits] :as block} (d/entity db e)
           property (property block)]
       (cond-> #:block{:uid         uid
                       :string      (or string "")
                       :open        (not (false? open))
                       :created     (known-time create)
                       :edited      (last-time edits)
                       :page        #:page{:uid (:block/uid (d/entity db page)) :title title}
                       :parent      (:block/uid (common-db/child-of-or-property-of block))
                       :child-count (held-count db e)}
         property (assoc :block/property property))))))


(defn path
  "The blocks that the block with this entity id is under, from the top of its page."
  [db e]
  (mapv (fn [e]
          (let [{:block/keys [uid string] :as block} (d/entity db e)
                property (property block)]
            (cond-> #:block{:uid uid :string (or string "")}
              property (assoc :block/property property))))
        (rseq (pop (common-db/get-parent-eids db e)))))
