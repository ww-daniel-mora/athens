(ns athens.self-hosted.near
  "The blocks around a centre, as one flat list: `blocks` is all of it. A page or a block
  with all that is under it is the same question, asked for a distance of 0.

  The space is made of trees. The first is that of the centre. The others are the pages
  that are some links away from it, the nearest first, and those that are as far in the
  order of their uids."
  (:require
    [athens.common-db         :as common-db]
    [athens.self-hosted.links :as links]
    [datascript.core          :as d]))


;; Places
;;
;; Where a block is in the space: `[distance depth uid path]`, with the uid of the top of
;; its tree. The path has a step for each block from there down to it, which sorts it
;; among those beside it. Nothing in a place is a number of items, so it stays good when
;; others come or go, also when the block itself is gone.

(def place-schema
  [:tuple nat-int? nat-int? :string [:vector :string]])


(defn- compare-paths
  "What a block holds comes after the block, and before what is beside the block."
  [a b]
  (or (first (remove zero? (map compare a b)))
      (compare (count a) (count b))))


(defn- held
  "The steps to what is right under `e`, with its entity id, in the order that a page
  shows them: properties by name, then children."
  [db e]
  (sort-by first
           (concat (for [{property :e} (d/datoms db :avet :block/property-of e)]
                     [(str "0" (common-db/property-key db property)) property])
                   (for [{child :v} (d/datoms db :eavt e :block/children)]
                     [(str "1" (common-db/v-by-ea db child :block/order)) child]))))


(defn- under
  "What is right under a thing, which has `:e`, `:depth` and `:path`."
  [db {:keys [e depth path] :as thing}]
  (for [[step held] (held db e)]
    (assoc thing :e held :depth (inc depth) :path (conj path step))))


(defn- depth-first
  "All that is in a tree, as a page is read, after the path `after` or from the start."
  [db top may-hold? after]
  (let [;; What the place is in is gone into and not given again. Of what is beside that,
        ;; only what comes later is left.
        still-to-come (fn [{:keys [path]} below]
                        (if-some [next (get after (count path))]
                          (for [{:keys [path] :as thing} below
                                :let  [order (compare (peek path) next)]
                                :when (not (neg? order))]
                            (assoc thing :on-the-way? (zero? order)))
                          (map #(dissoc % :on-the-way?) below)))]
    ;; A loop, since a page can be deeper than the stack.
    ((fn step
       [todo]
       (lazy-seq
         (when-some [{:keys [on-the-way?] :as thing} (peek todo)]
           (let [below (when (may-hold? thing) (under db thing))
                 todo  (into (pop todo) (reverse (cond->> below on-the-way? (still-to-come thing))))]
             (if on-the-way?
               (step todo)
               (cons thing (step todo)))))))
     [(cond-> top after (assoc :on-the-way? true))])))


(defn- breadth-first
  "All that is in some trees that are as far away: first what is highest in them."
  [db tops may-hold? after]
  (let [[_ after-depth after-uid after-path] after
        before? (fn [{:keys [depth uid path]}]
                  (and after
                       (not (pos? (let [by-depth (compare depth after-depth)
                                        by-uid   (compare uid after-uid)]
                                    (cond
                                      (not (zero? by-depth)) by-depth
                                      (not (zero? by-uid))   by-uid
                                      :else                  (compare-paths path after-path)))))))]
    (->> (iterate (fn [level] (mapcat #(under db %) (filter may-hold? level))) tops)
         (take-while seq)
         (sequence (comp cat (drop-while before?))))))


(defn blocks
  "Up to `n` blocks around the page or block `centre`, an entity id, from the start or
  after a place. A block is `{:e .. :top .. :depth .. :distance .. :place ..}`: its entity
  id and that of the top of its tree, how many levels it is below that, and how many
  links that is from the centre. A block that is the centre is the first one, with a depth
  of 0. A page is no block.

  - `:distance`: how many links away the farthest are, 0 when left out.
  - `:depth`: how many levels to go down. All of them when left out.
  - `:order`: `:reading`, one tree after the other, each as it is read, or `:nearest`, for
    each distance the highest blocks of all trees first.
  - `:fits?`: says of an entity id whether to have that block. What it holds is asked for
    itself."
  [db centre {:keys [distance depth order fits?] :or {distance 0 order :reading fits? any?}} after n]
  (let [[after-distance _ after-uid after-path] after
        top       (fn [distance e]
                    {:e e :top e :uid (common-db/v-by-ea db e :block/uid) :distance distance :depth 0 :path []})
        ;; A page near a block can be the one that the block is on.
        may-hold? (fn [{:keys [e distance] thing-depth :depth}]
                    (and (or (nil? depth) (< thing-depth depth))
                         (or (zero? distance) (not= e centre))))
        read      (fn [[distance pages]]
                    (let [tops   (sort-by :uid (map #(top distance %) pages))
                          after  (when (= distance after-distance) after)]
                      (if (= order :nearest)
                        (breadth-first db tops may-hold? after)
                        (sequence (mapcat (fn [{:keys [uid] :as top}]
                                            (depth-first db top may-hold? (when (and after (= uid after-uid)) after-path))))
                                  (drop-while #(and after (neg? (compare (:uid %) after-uid))) tops)))))]
    (into []
          (comp (map-indexed vector)
                (drop-while (fn [[distance _]] (and after (< distance after-distance))))
                (mapcat read)
                (remove (fn [{:keys [e distance]}] (and (pos? distance) (= e centre))))
                (filter (fn [{:keys [e]}] (and (common-db/v-by-ea db e :block/string) (fits? e))))
                (take n)
                (map (fn [{:keys [distance depth uid path] :as thing}]
                       (-> thing
                           (select-keys [:e :top])
                           (assoc :distance distance :depth depth :place [distance depth uid path])))))
          (links/near db centre distance))))
