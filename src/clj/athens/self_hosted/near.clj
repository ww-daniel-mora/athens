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
;; A place is a block, and what comes after it in the list as it is now. So it does not
;; matter when the blocks beside it get other keys, or a property another name. For when
;; that block is gone, a place has the blocks above it too, each with what it was sorted
;; by, and what comes after the gap is found.

;; A cursor goes into an address, so a place cannot be long. Uids are chosen by those who
;; make a block, and the key of a property is its name.
(def ^:private most-steps 20)
(def ^:private most-letters 4000)
(def ^:private longest-key 100)


(def place-schema
  "`[distance depth top steps]`: the uid of the page or block at the top of its tree, and
  `[uid key]` for the block and those above it, the lowest first."
  [:tuple nat-int? nat-int? :string [:vector {:min 1 :max most-steps} [:tuple :string :string]]])


(defn- parent-of
  [db e]
  (:db/id (common-db/child-of-or-property-of (d/entity db e))))


(defn- step
  "What sorts a block among those beside it, as a page shows them: properties by name, then
  children."
  [db e]
  (let [{:block/keys [property-of order]} (d/entity db e)]
    (if property-of
      (str "0" (common-db/property-key db e))
      (str "1" order))))


(defn- path-to
  "The steps from `top` down to `e`, or nil when it is not in there."
  [db top e]
  (loop [e e path ()]
    (cond
      (= e top) (vec path)
      (nil? e)  nil
      :else     (recur (parent-of db e) (cons (step db e) path)))))


(defn- short-enough
  "The first of the steps, and those after it that fit."
  [steps]
  (let [letters (reductions + (map (fn [[uid key]] (+ (count uid) (count key))) steps))]
    (into [(first steps)] (map second) (take-while (fn [[letters _]] (<= letters most-letters)) (map vector (rest letters) (rest steps))))))


(defn place
  "The place of one of the `blocks`."
  [db {:keys [e top distance depth]}]
  (let [uid  #(common-db/v-by-ea db % :block/uid)
        step (fn [e]
               (let [key (step db e)]
                 [(uid e) (subs key 0 (min longest-key (count key)))]))]
    [distance depth (uid top)
     (if (= e top)
       [[(uid top) ""]]
       (short-enough (into [] (comp (take-while #(not= % top)) (take most-steps) (map step)) (iterate #(parent-of db %) e))))]))


(defn- place-now
  "`:depth` and `:path` of what was read last in the tree of `top`. When it is gone, those
  of the `:gap?` that it left, where another block can be now. When all that the place knows
  is gone, the start of the tree: to read something twice is better than to miss it."
  [db top [_ depth _ steps]]
  (or (first (for [[[uid _] gone] (map vector steps (cons nil (map second steps)))
                   :let  [e    (:db/id (d/entity db [:block/uid uid]))
                          path (when e (path-to db top e))]
                   :when path]
               (if gone
                 {:depth depth :path (conj path gone) :gap? true}
                 {:depth (count path) :path path})))
      (when-some [[_ key] (peek steps)]
        (when (= depth (count steps))
          {:depth depth :path [key] :gap? true}))
      {:depth 0 :path []}))


(defn- compare-paths
  "What a block holds comes after the block, and before what is beside the block."
  [a b]
  (or (first (remove zero? (map compare a b)))
      (compare (count a) (count b))))


(defn- under
  "What is right under a thing, which has `:e`, `:depth` and `:path`."
  [db {:keys [e depth path] :as thing}]
  (sort-by (comp peek :path)
           (for [held (concat (map :e (d/datoms db :avet :block/property-of e))
                              (map :v (d/datoms db :eavt e :block/children)))]
             (assoc thing :e held :depth (inc depth) :path (conj path (step db held))))))


(defn- depth-first
  "All that is in a tree, as a page is read. From the start, or after a place, of which
  `place-now` says where it is."
  [db top may-hold? {after :path :keys [gap?] :as place}]
  (let [;; What the place is in is gone into and not given again. Of what is beside that,
        ;; only what comes later is left.
        still-to-come (fn [{:keys [path]} below]
                        (if-some [next (get after (count path))]
                          (let [in-gap? (and gap? (= (inc (count path)) (count after)))]
                            (for [{:keys [path] :as thing} below
                                  :let  [order (compare (peek path) next)]
                                  :when (not (neg? order))]
                              (assoc thing :on-the-way? (and (zero? order) (not in-gap?)))))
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
     [(cond-> top place (assoc :on-the-way? true))])))


(defn- breadth-first
  "All that is in some trees that are as far away: first what is highest in them. After a
  place, which has the `:uid` of its tree, or from the start."
  [db tops may-hold? after]
  (let [before? (fn [{:keys [depth uid path]}]
                  (when after
                    (let [order (or (first (remove zero? [(compare depth (:depth after)) (compare uid (:uid after))]))
                                    (compare-paths path (:path after)))]
                      (or (neg? order) (and (zero? order) (not (:gap? after)))))))]
    (->> (iterate (fn [level] (mapcat #(under db %) (filter may-hold? level))) tops)
         (take-while seq)
         (apply concat)
         (drop-while before?))))


(defn blocks
  "Up to `n` blocks around the page or block `centre`, an entity id, from the start or
  after a `place`. A block is `{:e .. :top .. :depth .. :distance ..}`: its entity id and
  that of the top of its tree, how many levels it is below that, and how many links that is
  from the centre. A block that is the centre is the first one, with a depth of 0. A page
  is no block.

  - `:distance`: how many links away the farthest are, 0 when left out.
  - `:depth`: how many levels to go down. All of them when left out.
  - `:order`: `:reading`, one tree after the other, each as it is read, or `:nearest`, for
    each distance the highest blocks of all trees first.
  - `:fits?`: says of an entity id whether to have that block. What it holds is asked for
    itself."
  [db centre {:keys [distance depth order fits?] :or {distance 0 order :reading fits? any?}} after n]
  (let [[after-distance _ after-uid] after
        top       (fn [distance e]
                    {:e e :top e :uid (common-db/v-by-ea db e :block/uid) :distance distance :depth 0 :path []})
        place-now (fn []
                    ;; Its tree can be gone. Then what comes after that is next.
                    (if-some [top (:db/id (d/entity db [:block/uid after-uid]))]
                      (assoc (place-now db top after) :uid after-uid)
                      {:depth (second after) :uid after-uid :path []}))
        ;; A page near a block can be the one that the block is on.
        may-hold? (fn [{:keys [e distance] thing-depth :depth}]
                    (and (or (nil? depth) (< thing-depth depth))
                         (or (zero? distance) (not= e centre))))
        read      (fn [[distance pages]]
                    (let [tops  (sort-by :uid (map #(top distance %) pages))
                          after (when (= distance after-distance) (place-now))]
                      (if (= order :nearest)
                        (breadth-first db tops may-hold? after)
                        ;; Not a transducer, which would read all of a tree for one block.
                        (mapcat (fn [{:keys [uid] :as top}]
                                  (depth-first db top may-hold? (when (= uid (:uid after)) after)))
                                (drop-while #(and after (neg? (compare (:uid %) after-uid))) tops)))))]
    (into []
          (comp (map-indexed vector)
                (drop-while (fn [[distance _]] (and after (< distance after-distance))))
                (mapcat read)
                (remove (fn [{:keys [e distance]}] (and (pos? distance) (= e centre))))
                (filter (fn [{:keys [e]}] (and (common-db/v-by-ea db e :block/string) (fits? e))))
                (take n)
                (map #(select-keys % [:e :top :depth :distance])))
          (links/near db centre distance))))
