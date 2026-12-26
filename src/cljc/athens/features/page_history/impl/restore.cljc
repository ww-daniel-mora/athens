(ns ^:no-doc athens.features.page-history.impl.restore
  "The edit that makes a page what it was."
  (:require
    [athens.common-db                  :as common-db]
    [athens.common-events.graph.atomic :as atomic]
    [athens.common-events.graph.ops    :as graph-ops]
    [athens.common.utils               :as utils]
    [datascript.core :as d]))


(defn- below
  "The blocks right under a block, each with its `:slot`: `:child`, or the name of the
  property that it is."
  [{:block/keys [children properties]}]
  (concat (for [[key block] properties] (assoc block :slot key))
          (for [block children] (assoc block :slot :child))))


(defn- places
  "Where each block of a page is, by uid: its `:parent`, `:slot` and `:index`, and the
  block itself. Without what people said about the blocks."
  [document uid]
  (into {}
        (mapcat (fn [parent]
                  (->> (below parent)
                       (remove (comp common-db/conversation :slot))
                       (map-indexed (fn [i block]
                                      [(:block/uid block) {:parent (:block/uid parent) :slot (:slot block) :index i :block block}])))))
        (tree-seq map?
                  #(remove (comp common-db/conversation :slot) (below %))
                  (assoc document :block/uid uid))))


(defn- own-uids
  "The document with a new uid for each block that is on another page now. That page
  keeps it, and this one gets a copy."
  [db now document]
  (letfn [(block
            [{:block/keys [uid children properties] :as b}]
            (cond-> b
              (and uid (not (now uid)) (common-db/e-by-av db :block/uid uid)) (assoc :block/uid (utils/gen-block-uid))
              children   (update :block/children #(mapv block %))
              properties (update :block/properties update-vals block)))]
    (block document)))


(defn- longest-rising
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


(defn- staying
  "Those of the children that need not move, given where they are now: as many as are
  in the right order already."
  [now parent children]
  (->> children
       (keep (fn [uid]
               (let [{:keys [index slot] :as place} (now uid)]
                 (when (= [parent :child] [(:parent place) slot])
                   {:uid uid :index index}))))
       longest-rising
       (into #{} (map :uid))))


(defn- made-since?
  "Whether it is certain that a block was made after `time`. Old changes have no time."
  [db time uid]
  (let [made (get-in (d/entity db [:block/uid uid]) [:block/create :event/time :time/ts])]
    (boolean (and made time (<= time made)))))


(defn ops
  "The operations that make the page with this uid what `document` says it was at
  `time`. The page keeps its name, because other pages use it. A block that is still
  there keeps its comments and reactions, one that comes back has those it had. A block
  that was somewhere else at that time stays on the page: nothing else has it. So does
  one of which that is not known."
  [db uid document time]
  (let [title    (common-db/get-page-title db uid)
        now      (places (common-db/get-internal-representation db [:block/uid uid]) uid)
        document (assoc (own-uids db now document) :block/uid uid)
        then     (places document uid)
        ;; A name can have one property. Who has it and is not to keep it makes way.
        evicted  (let [holds (into {} (for [[u {:keys [parent slot]}] now :when (string? slot)] [[parent slot] u]))]
                   (into #{} (for [[u {:keys [parent slot]}] then
                                   :let [holder (holds [parent slot])]
                                   :when (and holder (not= holder u))]
                               holder)))
        in       (fn [parent relation]
                   (assoc (if (= uid parent) {:page/title title} {:block/uid parent}) :relation relation))
        put      (fn [u place]
                   (if (now u)
                     (graph-ops/build-block-move-op db u place)
                     (graph-ops/build-block-new-op db u place)))
        arrange  (fn arrange
                   [parent]
                   (let [parent-uid (:block/uid parent)
                         children   (map :block/uid (:block/children parent))
                         stay       (staying (apply dissoc now evicted) parent-uid children)
                         known?     (or (= uid parent-uid) (now parent-uid))
                         blocks     (cond->> (below parent) known? (remove (comp common-db/conversation :slot)))]
                     (concat
                       (for [{u :block/uid :keys [slot]} blocks
                             :when (and (string? slot)
                                        (or (evicted u) (not= [parent-uid slot] ((juxt :parent :slot) (now u)))))]
                         (put u (in parent-uid {:page/title slot})))
                       (for [[before u] (map vector (cons nil children) children)
                             :when (not (stay u))]
                         (put u (if before {:block/uid before :relation :after} (in parent-uid :first))))
                       (mapcat arrange blocks))))
        guest?   (into #{} (filter #(and (not (then %)) (not (made-since? db time %)))) (keys now))
        kept?    (fn [u] (or (= uid u) (then u) (guest? u)))
        gone     (for [[u {:keys [parent]}] now
                       :when (and (not (kept? u)) (kept? parent) (not (guest? parent)))]
                   (atomic/make-block-remove-op u))
        blocks   (->> (tree-seq map?
                                #(cond->> (below %)
                                   (or (= uid (:block/uid %)) (now (:block/uid %))) (remove (comp common-db/conversation :slot)))
                                document)
                      rest)]
    (->> (concat (for [u (into evicted (filter #(not (kept? (:parent (now %))))) guest?)]
                   (atomic/make-block-move-op u (in uid :last)))
                 (arrange document)
                 gone
                 (for [{:block/keys [open?] u :block/uid} blocks
                       :let [{was :block/open?} (:block (now u))]
                       :when (not= (not (false? open?)) (not (false? was)))]
                   (atomic/make-block-open-op u (not (false? open?))))
                 (for [{:block/keys [string] u :block/uid} blocks
                       :let [was (get-in now [u :block :block/string] "")]
                       :when (not= (or string "") was)]
                   (graph-ops/build-block-save-op db u (or string ""))))
         (mapcat #(if (graph-ops/atomic-composite? %) (graph-ops/extract-atomics %) [%]))
         distinct
         vec)))
